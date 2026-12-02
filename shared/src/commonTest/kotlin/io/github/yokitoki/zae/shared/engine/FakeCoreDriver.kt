package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.TunnelState

/**
 * Фейковый драйвер ядра для тестов общего кода.
 *
 * Позволяет проверить движок без нативного слоя: события задаются вручную,
 * а действия фиксируются для последующей проверки.
 */
class FakeCoreDriver : CoreDriver {

    /** Созданные сессии: идентификатор → профиль. */
    val sessions = mutableMapOf<String, String>()

    /** Очередь событий по сессиям. */
    val events = mutableMapOf<String, MutableList<CoreEvent>>()

    /** Состояния сессий. */
    val states = mutableMapOf<String, TunnelState>()

    /** Счётчики трафика. */
    val stats = mutableMapOf<String, TunnelStats>()

    /** Вызовы `stopSession`. */
    val stoppedSessions = mutableListOf<String>()

    /** Переданные учётные данные. */
    val credentials = mutableListOf<Triple<String, String, String>>()

    /** Переданные ответы на challenge. */
    val challengeResponses = mutableListOf<Pair<String, String>>()

    /** Отмены аутентификации. */
    val cancelledAuth = mutableListOf<String>()

    /** Конфигурации, переданные при создании сессии. */
    val createdConfigs = mutableMapOf<String, String>()

    private var counter = 0

    override fun createSession(profileId: String, config: String, maxAuthAttempts: Int): String {
        val id = "session-${++counter}"
        sessions[id] = profileId
        states[id] = TunnelState.CONNECTING
        createdConfigs[id] = config
        return id
    }

    override fun stopSession(sessionId: String) {
        stoppedSessions += sessionId
        states[sessionId] = TunnelState.IDLE
    }

    override fun provideCredentials(sessionId: String, username: String, password: String) {
        credentials += Triple(sessionId, username, password)
    }

    override fun provideChallengeResponse(sessionId: String, response: String) {
        challengeResponses += sessionId to response
    }

    override fun cancelAuth(sessionId: String) {
        cancelledAuth += sessionId
    }

    override fun pollEvents(sessionId: String): List<CoreEvent> =
        events[sessionId]?.toList().orEmpty().also {
            events[sessionId]?.clear()
        }

    override fun droppedEvents(sessionId: String): Long = 0

    override fun sessionState(sessionId: String): TunnelState =
        states[sessionId] ?: TunnelState.IDLE

    override fun sessionStats(sessionId: String): TunnelStats =
        stats[sessionId] ?: TunnelStats.ZERO

    override fun activeSessionIds(): List<String> =
        sessions.filterValues { true }.keys.toList()

    override fun sessionProfileId(sessionId: String): String? = sessions[sessionId]

    /** Кладёт событие в очередь сессии. */
    fun emit(sessionId: String, event: CoreEvent) {
        events.getOrPut(sessionId) { mutableListOf() } += event
    }
}
