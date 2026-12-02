package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.DomainError
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.TunnelAdmission
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.domain.TunnelStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Реализация [TunnelEngine] поверх драйвера ядра.
 *
 * Драйвер отвечает только за нативную часть: создание сессии, передачу
 * ответов и отдачу событий. Всё, что связано с правилами приложения,
 * живёт здесь:
 *
 * - проверка инварианта «не более одного полного туннеля»;
 * - перевод состояний ядра в [TunnelState] с учётом правил переходов;
 * - опрос событий и обновление списка сессий;
 * - обработка запросов аутентификации.
 */
class DefaultTunnelEngine(
    private val driver: CoreDriver,
    private val scope: CoroutineScope,
    private val maxAuthAttempts: Int = 0,
    private val pollIntervalMs: Long = 250,
    private val autoPoll: Boolean = true,
) : TunnelEngine {

    private val _sessions = MutableStateFlow<List<TunnelSession>>(emptyList())
    override val sessions: StateFlow<List<TunnelSession>> = _sessions.asStateFlow()

    private val mutex = Mutex()

    /** Профиль, соответствующий каждой сессии: ядро о профиле не знает. */
    private val profiles = mutableMapOf<SessionId, Profile>()

    /** Фоновый опрос событий ядра. */
    private var pollJob: Job? = null

    override suspend fun connect(profile: Profile, config: String): SessionId =
        mutex.withLock {
            val active = _sessions.value.filter { it.isOccupyingSlot }
            val activeTypes = active.mapNotNull { session ->
                profiles[session.id]?.tunnelType
            }
            val activeProfileId = active.firstOrNull()?.profileId

            TunnelAdmission.requireAdmissible(profile, activeTypes, activeProfileId)

            val sessionId = SessionId(
                driver.createSession(profile.id.value, config, maxAuthAttempts),
            )
            profiles[sessionId] = profile

            val session = TunnelSession(
                id = sessionId,
                profileId = profile.id,
                state = TunnelState.CONNECTING,
            )
            _sessions.value = _sessions.value.filterNot { it.id == sessionId } + session

            startPolling()

            sessionId
        }

    override suspend fun disconnect(sessionId: SessionId) {
        mutex.withLock {
            driver.stopSession(sessionId.value)
            profiles.remove(sessionId)
            _sessions.value = _sessions.value.filterNot { it.id == sessionId }
        }
    }

    override suspend fun respondToAuth(sessionId: SessionId, response: AuthResponse) {
        when (response) {
            is AuthResponse.Credentials -> driver.provideCredentials(
                sessionId.value,
                response.username,
                response.password,
            )

            is AuthResponse.DynamicCode -> driver.provideChallengeResponse(
                sessionId.value,
                response.code,
            )

            is AuthResponse.StaticAnswer -> driver.provideChallengeResponse(
                sessionId.value,
                response.answer,
            )
        }
    }

    override suspend fun cancelAuth(sessionId: SessionId) {
        driver.cancelAuth(sessionId.value)
        mutex.withLock {
            val current = _sessions.value.firstOrNull { it.id == sessionId } ?: return@withLock
            val updated = current.copy(
                state = resolveState(current.state, TunnelState.ERROR),
                errorMessage = DomainError.AuthCancelledError().message,
                authChallenge = null,
            )
            _sessions.value = _sessions.value.filterNot { it.id == sessionId } + updated
        }
    }

    override suspend fun restoreState(): List<TunnelSession> = mutex.withLock {
        val restored = driver.activeSessionIds().map { id ->
            val sessionId = SessionId(id)
            val profileId = driver.sessionProfileId(id)
                ?.let { ProfileId(it) }
                ?: ProfileId("неизвестный профиль")

            val existing = _sessions.value.firstOrNull { it.id == sessionId }

            TunnelSession(
                id = sessionId,
                profileId = existing?.profileId ?: profileId,
                state = driver.sessionState(id),
                stats = driver.sessionStats(id),
                authChallenge = existing?.authChallenge,
                errorMessage = existing?.errorMessage,
                tunnelInterface = existing?.tunnelInterface,
                tunnelMtu = existing?.tunnelMtu,
                tunnelAddresses = existing?.tunnelAddresses ?: emptyList(),
                tunnelDnsServers = existing?.tunnelDnsServers ?: emptyList(),
                tunnelDnsState = existing?.tunnelDnsState,
            )
        }

        _sessions.value = restored
        restored
    }

    override fun session(sessionId: SessionId): TunnelSession? =
        _sessions.value.firstOrNull { it.id == sessionId }

    override fun sessionOf(profileId: ProfileId): TunnelSession? =
        _sessions.value.firstOrNull { it.profileId == profileId }

    /**
     * Запускает фоновый опрос событий, если он ещё не работает.
     */
    private fun startPolling() {
        if (!autoPoll) {
            return
        }
        if (pollJob?.isActive == true) {
            return
        }
        pollJob = scope.launch {
            while (true) {
                pollOnce()
                delay(pollIntervalMs)
            }
        }
    }

    /**
     * Забирает события всех сессий и обновляет их состояния.
     *
     * Метод открыт: тесты вызывают его напрямую, чтобы не зависеть от
     * фонового потока.
     */
    suspend fun pollOnce() {
        val sessionIds = mutex.withLock { _sessions.value.map { it.id } }

        sessionIds.forEach { sessionId ->
            val events = driver.pollEvents(sessionId.value)
            if (events.isEmpty()) {
                return@forEach
            }
            mutex.withLock {
                events.forEach { event -> applyEvent(sessionId, event) }
            }
        }
    }

    /**
     * Применяет событие ядра к сессии.
     */
    private fun applyEvent(sessionId: SessionId, event: CoreEvent) {
        val current = _sessions.value.firstOrNull { it.id == sessionId } ?: return

        val updated = when (event) {
            is CoreEvent.StateChanged -> current.copy(
                state = resolveState(current.state, event.state),
            )

            is CoreEvent.AuthRequired -> current.copy(
                state = resolveState(current.state, TunnelState.AUTHENTICATING),
                authChallenge = event.toChallenge(),
            )

            is CoreEvent.Stats -> current.copy(stats = event.stats)

            is CoreEvent.Failure -> current.copy(
                state = resolveState(current.state, TunnelState.ERROR),
                errorMessage = event.message,
                authChallenge = null,
            )

            is CoreEvent.Log -> current
        }

        _sessions.value = _sessions.value.filterNot { it.id == sessionId } + updated
    }

    /**
     * Переводит состояние ядра в состояние приложения.
     *
     * Если переход запрещён правилами (например, ядро прислало состояние
     * «не подключено» сразу после подключения), состояние не меняется:
     * так интерфейс не покажет невозможную последовательность.
     */
    private fun resolveState(from: TunnelState, to: TunnelState): TunnelState =
        TunnelStateMachine.transition(from, to) ?: from

    /**
     * Преобразует событие запроса аутентификации в доменную модель.
     */
    private fun CoreEvent.AuthRequired.toChallenge(): AuthChallenge = when {
        isStatic -> AuthChallenge.StaticChallenge(prompt = challenge, echo = false)
        dynamic -> AuthChallenge.DynamicChallenge(
            prompt = challenge,
            codeLength = DEFAULT_OTP_LENGTH,
            masked = true,
        )
        wantsUsername || wantsPassword -> AuthChallenge.UsernamePassword(
            prompt = challenge.ifEmpty { "Введите логин и пароль" },
            passwordPrompt = "Введите пароль",
            rememberUsername = wantsUsername,
        )
        else -> AuthChallenge.UsernamePassword(
            prompt = challenge.ifEmpty { "Введите логин и пароль" },
            passwordPrompt = "Введите пароль",
            rememberUsername = false,
        )
    }

    private companion object {
        /** Длина кода по умолчанию, когда ядро не сообщил её. */
        const val DEFAULT_OTP_LENGTH = 6
    }
}
