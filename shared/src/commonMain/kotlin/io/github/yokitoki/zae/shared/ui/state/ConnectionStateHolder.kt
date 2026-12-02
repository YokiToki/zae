package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.DomainError
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelEngine
import io.github.yokitoki.zae.shared.engine.TunnelSession
import io.github.yokitoki.zae.shared.ovpn.Ipv6Policy
import io.github.yokitoki.zae.shared.ovpn.ProfileStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Состояние экрана соединения.
 *
 * @property session активная сессия туннеля.
 * @property challenge ожидающий ответа запрос аутентификации.
 * @property errorMessage текст последней ошибки.
 * @property isBusy выполняется длительная операция.
 */
data class ConnectionScreenState(
    val session: TunnelSession? = null,
    val challenge: AuthChallenge? = null,
    val errorMessage: String? = null,
    val isBusy: Boolean = false,
) {
    /** Признак активного туннеля. */
    val isConnected: Boolean get() = session?.state?.isActive == true

    /** Признак ожидания ввода от пользователя. */
    val awaitsInput: Boolean get() = challenge != null
}

/**
 * State holder экрана соединения.
 *
 * Объединяет движок туннелей и хранилище конфигураций: профиль хранится
 * на диске, а ядру передаётся его содержимое.
 *
 * Состояние туннеля берётся напрямую из движка: держатель не заводит
 * собственного вечного опроса, поэтому его можно использовать и в
 * тестах, и в приложении.
 *
 * @param engine движок туннелей.
 * @param storage хранилище конфигураций.
 * @param scope область корутин, в которой выполняются действия.
 */
class ConnectionStateHolder(
    private val engine: TunnelEngine,
    private val storage: ProfileStorage,
    private val scope: CoroutineScope,
) {

    /** Сессии туннелей: источник состояния экрана. */
    val sessions: StateFlow<List<TunnelSession>> = engine.sessions

    private val _errorMessage = MutableStateFlow<String?>(null)

    /** Текст последней ошибки. */
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)

    /** Признак выполняющейся длительной операции. */
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    /**
     * Собирает состояние экрана из текущих значений.
     */
    fun screenState(): ConnectionScreenState {
        val sessions = sessions.value
        val session = sessions.firstOrNull { it.state.isActive } ?: sessions.firstOrNull()
        return ConnectionScreenState(
            session = session,
            challenge = session?.authChallenge
                ?.takeIf { session.state == TunnelState.AUTHENTICATING },
            errorMessage = errorMessage.value,
            isBusy = isBusy.value,
        )
    }

    /**
     * Подключает профиль.
     *
     * @param profile профиль подключения.
     */
    fun connect(profile: Profile) {
        scope.launch {
            _isBusy.value = true
            _errorMessage.value = null
            val config = readConfig(profile)
            if (config == null) {
                _isBusy.value = false
                _errorMessage.value = "Файл конфигурации не найден: ${profile.id.value}"
                return@launch
            }
            try {
                engine.connect(profile, config)
            } catch (error: DomainError) {
                _errorMessage.value = error.message
            } catch (error: Throwable) {
                // Платформенный слой может сообщить о проблеме иначе, чем
                // домен: например, недоступен привилегированный помощник.
                // Пользователь должен видеть причину, а не молчаливый сбой.
                _errorMessage.value = error.message
                    ?: "Не удалось подключиться: ${error::class.simpleName}"
            } finally {
                _isBusy.value = false
            }
        }
    }

    /**
     * Отключает активный туннель.
     */
    fun disconnect() {
        scope.launch {
            val sessionId = sessions.value.firstOrNull { it.state.isActive }?.id
                ?: sessions.value.firstOrNull()?.id
                ?: return@launch
            engine.disconnect(sessionId)
            _errorMessage.value = null
        }
    }

    /**
     * Передаёт ответ на запрос аутентификации.
     */
    fun respondToAuth(response: AuthResponse) {
        scope.launch {
            val sessionId = sessions.value.firstOrNull { it.awaitsAuthentication }?.id
                ?: return@launch
            engine.respondToAuth(sessionId, response)
        }
    }

    /**
     * Отменяет ожидание ответа на запрос аутентификации.
     */
    fun cancelAuth() {
        scope.launch {
            val sessionId = sessions.value.firstOrNull { it.awaitsAuthentication }?.id
                ?: return@launch
            engine.cancelAuth(sessionId)
        }
    }

    /**
     * Восстанавливает состояние туннеля без нового подключения.
     */
    fun restoreState() {
        scope.launch {
            engine.restoreState()
        }
    }

    /**
     * Сообщает о внешней ошибке.
     *
     * Ошибка может прийти из платформенного слоя: например, при отзыве
     * VPN-разрешения на Android. Такой причине нет в домене, поэтому
     * платформа передаёт её сюда текстом.
     *
     * @param message текст ошибки для пользователя.
     */
    fun reportError(message: String) {
        _errorMessage.value = message
    }

    /**
     * Сбрасывает текст ошибки.
     */
    fun dismissError() {
        _errorMessage.value = null
    }

    /**
     * Возвращает идентификатор сессии профиля.
     */
    fun sessionIdOf(profileId: io.github.yokitoki.zae.shared.domain.ProfileId): SessionId? =
        engine.sessionOf(profileId)?.id

    /**
     * Читает содержимое конфигурации профиля.
     */
    private fun readConfig(profile: Profile): String? {
        val path = profile.configPath ?: return null
        if (!storage.exists(path)) {
            return null
        }
        return runCatching { storage.read(path) }
            .getOrNull()
            ?.let { Ipv6Policy.apply(it, profile.metadata.ipv6Allowed) }
    }
}
