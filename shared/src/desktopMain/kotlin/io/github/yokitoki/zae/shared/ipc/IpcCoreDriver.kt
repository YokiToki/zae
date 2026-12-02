package io.github.yokitoki.zae.shared.ipc

import io.github.yokitoki.zae.shared.domain.DomainError
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.CoreDriver
import io.github.yokitoki.zae.shared.engine.CoreEvent
import io.github.yokitoki.zae.shared.engine.toTunnelState
import io.github.yokitoki.zae.shared.engine.TunnelStats

/**
 * Драйвер ядра поверх IPC-протокола версии 1.
 *
 * Драйвер обращается к привилегированному помощнику: сам процесс
 * приложения не может создавать туннель, поэтому все привилегированные
 * операции выполняет помощник.
 *
 * Известные ограничения протокола версии 1 (исправляются вместе с
 * помощником, а не в приложении):
 * - запрос аутентификации не передаётся помощником, поэтому ввод
 *   логина и пароля поддерживается только на этапе подключения;
 * - события сессии не выталкиваются, состояние опрашивается командой
 *   `ListSessions`.
 */
class IpcCoreDriver(
    private val client: IpcClient = IpcClient(),
) : CoreDriver {

    /** Профиль каждой сессии. */
    private val profiles = mutableMapOf<String, String>()

    /** Учётные данные, переданные после создания сессии. */
    private val credentials = mutableMapOf<String, Pair<String, String>>()

    /** Последнее известное состояние сессии — для выявления изменений. */
    private val lastStates = mutableMapOf<String, TunnelState>()

    /** Последние известные счётчики сессии. */
    private val lastStats = mutableMapOf<String, TunnelStats>()

    /** Псевдонимы сессий: после переподключения старый идентификатор
     *  остаётся действительным для приложения. */
    private val aliases = mutableMapOf<String, String>()

    override fun createSession(profileId: String, config: String, maxAuthAttempts: Int): String {
        val response = client.request(
            IpcCommand.CONNECT,
            listOf(
                IpcField(IpcFieldId.PROFILE_ID, profileId.encodeToByteArray()),
                IpcField(IpcFieldId.CONFIG, config.encodeToByteArray()),
            ),
        ) ?: throw DomainError.HelperUnavailableError()

        val status = response.uint32(IpcFieldId.STATUS)
            ?: throw DomainError.HelperUnavailableError("Помощник не вернул статус запроса")
        if (status != 0L) {
            throw DomainError.ConnectionRejectedError(
                response.string(IpcFieldId.MESSAGE) ?: "Помощник отклонил подключение",
            )
        }

        val sessionId = response.string(IpcFieldId.SESSION_ID)
            ?: throw DomainError.HelperUnavailableError("Помощник не вернул идентификатор сессии")

        profiles[sessionId] = profileId
        lastStates[sessionId] = TunnelState.CONNECTING
        return sessionId
    }

    override fun stopSession(sessionId: String) {
        val actual = resolve(sessionId)
        client.request(
            IpcCommand.DISCONNECT,
            listOf(IpcField(IpcFieldId.SESSION_ID, actual.encodeToByteArray())),
        )
        profiles.remove(actual)
        lastStates.remove(actual)
        lastStats.remove(actual)
        aliases.remove(sessionId)
    }

    override fun provideCredentials(sessionId: String, username: String, password: String) {
        credentials[resolve(sessionId)] = username to password
    }

    override fun provideChallengeResponse(sessionId: String, response: String) {
        // Протокол версии 1 не передаёт ответ на challenge отдельно:
        // он уходит в том же поле `ChallengeResponse`, что и пароль.
        credentials[resolve(sessionId)] = "" to response
    }

    override fun cancelAuth(sessionId: String) {
        stopSession(sessionId)
    }

    override fun pollEvents(sessionId: String): List<CoreEvent> {
        val actual = resolve(sessionId)
        val response = client.request(IpcCommand.LIST_SESSIONS) ?: return emptyList()
        val status = response.uint32(IpcFieldId.STATUS) ?: return emptyList()
        if (status != 0L) {
            return listOf(
                CoreEvent.Failure(
                    response.string(IpcFieldId.MESSAGE) ?: "Помощник отклонил запрос",
                ),
            )
        }

        val session = client.parseSessions(response).firstOrNull { it.id == actual }
            ?: return emptyList()

        val events = mutableListOf<CoreEvent>()

        val state = session.state.toTunnelState()
        if (lastStates[actual] != state) {
            lastStates[actual] = state
            events += CoreEvent.StateChanged(state)
        }

        val stats = TunnelStats(
            bytesIn = session.bytesIn,
            bytesOut = session.bytesOut,
        )
        if (lastStats[actual] != stats) {
            lastStats[actual] = stats
            events += CoreEvent.Stats(stats)
        }

        return events
    }

    override fun droppedEvents(sessionId: String): Long = 0

    override fun sessionState(sessionId: String): TunnelState =
        lastStates[resolve(sessionId)] ?: TunnelState.IDLE

    override fun sessionStats(sessionId: String): TunnelStats =
        lastStats[resolve(sessionId)] ?: TunnelStats.ZERO

    override fun activeSessionIds(): List<String> {
        val response = client.request(IpcCommand.LIST_SESSIONS) ?: return emptyList()
        if ((response.uint32(IpcFieldId.STATUS) ?: 0L) != 0L) {
            return emptyList()
        }
        return client.parseSessions(response).map { it.id }
    }

    override fun sessionProfileId(sessionId: String): String? = profiles[resolve(sessionId)]

    /**
     * Разрешает псевдоним сессии в настоящий идентификатор.
     */
    private fun resolve(sessionId: String): String = aliases[sessionId] ?: sessionId
}

/**
 * Переводит состояние сессии протокола в состояние приложения.
 */
private fun Long.toTunnelState(): TunnelState = toInt().toTunnelState()
