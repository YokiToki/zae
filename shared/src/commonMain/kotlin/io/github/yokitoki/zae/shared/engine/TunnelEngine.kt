package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import kotlinx.coroutines.flow.StateFlow

/**
 * Публичный API управления туннелями.
 *
 * Контракт общий для обеих платформ: Android TV и macOS отличаются только
 * реализацией [CoreDriver], весь остальной код — общий.
 *
 * Особенности контракта:
 * - [connect] не поднимает второй полный туннель: такой запрос отклоняется
 *   типизированной ошибкой `MultipleFullTunnelError`;
 * - [restoreState] восстанавливает картину туннелей **без** нового
 *   подключения: если туннель уже работает, он продолжает работать;
 * - [respondToAuth] и [cancelAuth] управляют ожиданием ответа сервера.
 */
interface TunnelEngine {

    /** Состояния всех известных сессий. */
    val sessions: StateFlow<List<TunnelSession>>

    /**
     * Подключает профиль.
     *
     * @param profile профиль подключения.
     * @param config текст конфигурации `.ovpn`.
     * @return идентификатор созданной сессии.
     * @throws io.github.yokitoki.zae.shared.domain.DomainError.MultipleFullTunnelError
     *   если уже работает полный туннель.
     */
    suspend fun connect(profile: Profile, config: String): SessionId

    /** Отключает сессию. */
    suspend fun disconnect(sessionId: SessionId)

    /** Передаёт ответ на запрос аутентификации. */
    suspend fun respondToAuth(sessionId: SessionId, response: AuthResponse)

    /** Отменяет ожидание ответа на запрос аутентификации. */
    suspend fun cancelAuth(sessionId: SessionId)

    /**
     * Восстанавливает состояние сессий.
     *
     * Метод не устанавливает соединение: он лишь опрашивает ядро и
     * возвращает актуальные состояния. Нужен после перезапуска интерфейса
     * или процесса приложения.
     */
    suspend fun restoreState(): List<TunnelSession>

    /** Возвращает состояние конкретной сессии. */
    fun session(sessionId: SessionId): TunnelSession?

    /** Возвращает сессию по профилю, если она есть. */
    fun sessionOf(profileId: ProfileId): TunnelSession?
}
