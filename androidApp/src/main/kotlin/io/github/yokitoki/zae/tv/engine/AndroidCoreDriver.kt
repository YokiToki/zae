package io.github.yokitoki.zae.tv.engine

import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.CoreDriver
import io.github.yokitoki.zae.shared.engine.CoreEvent
import io.github.yokitoki.zae.shared.engine.TunnelStats
import io.github.yokitoki.zae.shared.engine.toTunnelState
import io.github.yokitoki.zae.tv.native.ZaeNative
import io.github.yokitoki.zae.tv.vpn.RevokeBridge
import io.github.yokitoki.zae.tv.vpn.SingleTunnelGuard
import android.util.Log

/**
 * Драйвер ядра поверх нативной библиотеки `libzae.so`.
 *
 * Приложение на Android TV работает с ядром напрямую: привилегированный
 * помощник не нужен, тун-интерфейс создаёт `VpnService`.
 *
 * События ядро отдаёт строками вида `kind|state|isDynamic|challenge|
 * message`. Разбор строки вынесен в отдельные функции, чтобы его можно
 * было проверить без нативной библиотеки.
 *
 * @param guard реестр единственного системного туннеля: Android разрешает
 *   приложению держать только один VPN-туннель, поэтому второе подключение
 *   отклоняется типизированной ошибкой, а работающий туннель не трогается.
 */
class AndroidCoreDriver(
    private val guard: SingleTunnelGuard = SingleTunnelGuard.shared,
) : CoreDriver {

    /** Профиль каждой сессии. */
    private val profiles = mutableMapOf<String, String>()

    override fun createSession(profileId: String, config: String, maxAuthAttempts: Int): String {
        // Проверка до обращения к ядру: второй туннель не должен оставить
        // после себя осиротевшую сессию ядра.
        guard.requireAvailable()
        val sessionId = ZaeNative.createSession(profileId, config, maxAuthAttempts)
        guard.acquire(sessionId)
        profiles[sessionId] = profileId
        Log.i(TAG, "Сессия ядра создана: $sessionId")
        return sessionId
    }

    override fun stopSession(sessionId: String) {
        ZaeNative.stopSession(sessionId)
        profiles.remove(sessionId)
        guard.release(sessionId)
        Log.i(TAG, "Сессия ядра остановлена: $sessionId")
    }

    override fun provideCredentials(sessionId: String, username: String, password: String) {
        ZaeNative.provideCredentials(sessionId, username, password)
    }

    override fun provideChallengeResponse(sessionId: String, response: String) {
        ZaeNative.provideChallengeResponse(sessionId, response)
    }

    override fun cancelAuth(sessionId: String) {
        ZaeNative.cancelAuth(sessionId)
        // Отменённая аутентификация означает, что туннель не поднят:
        // слот единственного системного туннеля освобождается, иначе
        // следующее подключение было бы отклонено как второе.
        guard.release(sessionId)
        Log.i(TAG, "Аутентификация отменена: $sessionId")
    }

    override fun pollEvents(sessionId: String): List<CoreEvent> {
        val events = mutableListOf<CoreEvent>()
        // Отзыв разрешения VPN приходит системой, а общее состояние сессии
        // живёт в общем коде. Мост отдаёт причину отзыва событием ошибки:
        // общий движок переводит сессию в состояние «ошибка» с этой
        // причиной.
        RevokeBridge.takeFailure(sessionId)?.let { reason ->
            events += CoreEvent.Failure(reason)
        }
        events += ZaeNative.pollEvents(sessionId).mapNotNull { raw -> parseEvent(raw, sessionId) }

        // Сессия, которая больше не держит туннель, освобождает слот:
        // иначе после неудачного подключения следующее подключение было бы
        // отклонено как второе, хотя туннеля уже нет.
        val nativeState = ZaeNative.sessionState(sessionId)
        if (nativeState == STATE_DISCONNECTED || nativeState == STATE_ERROR) {
            guard.release(sessionId)
        }
        return events
    }

    override fun droppedEvents(sessionId: String): Long = ZaeNative.droppedEvents(sessionId)

    override fun sessionState(sessionId: String): TunnelState =
        ZaeNative.sessionState(sessionId).toTunnelState()

    override fun sessionStats(sessionId: String): TunnelStats {
        val values = ZaeNative.sessionStats(sessionId)
        if (values.size < 5) {
            return TunnelStats.ZERO
        }
        return TunnelStats(
            bytesIn = values[0],
            bytesOut = values[1],
            packetsIn = values[2],
            packetsOut = values[3],
            connectedSeconds = values[4],
        )
    }

    override fun activeSessionIds(): List<String> = profiles.keys.toList()

    override fun sessionProfileId(sessionId: String): String? = profiles[sessionId]

    /**
     * Разбирает событие ядра.
     *
     * @param raw строка вида `kind|state|isDynamic|challenge|message`.
     * @param sessionId идентификатор сессии: нужен для чтения счётчиков.
     * @return событие либо `null`, если строка повреждена.
     */
    internal fun parseEvent(raw: String, sessionId: String): CoreEvent? {
        val parts = raw.split('|', limit = 5)
        if (parts.size < 5) {
            return null
        }
        val kind = parts[0].toIntOrNull() ?: return null
        val state = parts[1].toIntOrNull() ?: return null
        val isDynamic = parts[2] == "1"
        val challenge = parts[3]
        val message = parts[4]

        return when (kind) {
            KIND_STATE_CHANGED -> CoreEvent.StateChanged(state.toTunnelState())
            KIND_AUTH_REQUIRED -> CoreEvent.AuthRequired(
                challenge = challenge,
                dynamic = isDynamic,
                wantsUsername = false,
                wantsPassword = true,
                isStatic = false,
            )

            KIND_LOG -> CoreEvent.Log(message)
            KIND_STATS -> CoreEvent.Stats(sessionStats(sessionId))

            KIND_ERROR -> CoreEvent.Failure(message)
            else -> null
        }
    }

    private companion object {
        /** Тег журнала драйвера. */
        const val TAG = "ZaeCore"

        /** Нативное состояние «сессия отключена». */
        const val STATE_DISCONNECTED = 0

        /** Нативное состояние «ошибка сессии». */
        const val STATE_ERROR = 4

        /** Событие «состояние изменилось». */
        const val KIND_STATE_CHANGED = 0

        /** Событие «запрошены учётные данные». */
        const val KIND_AUTH_REQUIRED = 1

        /** Событие «строка журнала». */
        const val KIND_LOG = 2

        /** Событие «обновились счётчики». */
        const val KIND_STATS = 3

        /** Событие «ошибка». */
        const val KIND_ERROR = 4
    }
}
