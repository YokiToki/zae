package io.github.yokitoki.zae.tv.ui

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.tv.vpn.SingleSystemTunnelError
import io.github.yokitoki.zae.tv.vpn.SingleTunnelGuard
import io.github.yokitoki.zae.tv.vpn.ZaeVpnService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Действия подключения на Android TV.
 *
 * Контроллер прячет платформенные детали: запуск VPN-сервиса, который
 * создаёт тун-интерфейс, и проверку «системный туннель уже работает».
 * Правила подключения при этом остаются общими: состояние туннеля ведёт
 * общий движок, а контроллер только инициирует действия.
 *
 * @param context контекст приложения.
 * @param container сборка общего кода приложения.
 */
class TvConnectionController(
    private val context: Context,
    private val container: ZaeAppContainer,
) {

    private val _message = MutableStateFlow<String?>(null)

    /** Текст последней ошибки, показанный пользователю. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /**
     * Подключает профиль.
     *
     * Второе подключение отклоняется: Android разрешает приложению держать
     * один системный туннель, а работающий туннель должен продолжать
     * работать.
     *
     * @param profile профиль подключения.
     * @return текст ошибки, если подключение отклонено; null, если подключение
     *   запущено.
     */
    fun connect(profile: Profile): String? {
        val active = activeSessionId()
        if (active != null) {
            val error = SingleSystemTunnelError(active)
            _message.value = error.message
            return error.message
        }
        _message.value = null
        startService()
        container.connectionHolder.connect(profile)
        return null
    }

    /** Отключает активный туннель. */
    fun disconnect() {
        _message.value = null
        container.connectionHolder.disconnect()
    }

    /** Сбрасывает текст ошибки. */
    fun clearMessage() {
        _message.value = null
    }

    /**
     * Показывает пользователю сообщение.
     *
     * @param text текст сообщения.
     */
    fun showMessage(text: String) {
        _message.value = text
    }

    /**
     * Идентификатор сессии работающего туннеля.
     *
     * Сессия, завершившаяся ошибкой, туннелем не считается: её слот уже
     * освобождён, и подключиться можно снова.
     */
    private fun activeSessionId(): String? {
        val guard = SingleTunnelGuard.shared
        if (!guard.isActive) {
            return null
        }
        val session = container.connectionHolder.sessions.value.firstOrNull()
        if (session != null && session.state.isSettled) {
            return null
        }
        return guard.activeSessionId
    }

    /**
     * Запускает VPN-сервис.
     *
     * Без работающего сервиса ядро не сможет создать тун-интерфейс: сервис
     * обращается к системе за интерфейсом и защищает транспортные сокеты.
     */
    private fun startService() {
        val intent = Intent(context, ZaeVpnService::class.java)
        ContextCompat.startForegroundService(context, intent)
    }
}
