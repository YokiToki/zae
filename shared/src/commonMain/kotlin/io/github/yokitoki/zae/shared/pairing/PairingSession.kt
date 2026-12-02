package io.github.yokitoki.zae.shared.pairing

/**
 * Состояние сессии сопряжения.
 *
 * Класс отвечает за три вещи, которые обязательны по проектным решениям:
 *
 * - **лимит попыток ввода кода.** Шестизначный код можно перебирать
 *   онлайн, поэтому сессия допускает ограниченное число попыток, а после
 *   исчерпания закрывается и уничтожает временные ключи;
 * - **таймаут.** Сессия, в которой handshake не завершён вовремя,
 *   закрывается;
 * - **жизненный цикл ключей.** Временные ключи стираются при закрытии.
 *
 * Класс не зависит от криптографии: рукопожатие подставляется фабрикой,
 * поэтому состояние сессии проверяется обычными тестами без сети и без
 * криптографии.
 */
class PairingSession(
    /** Роль стороны в рукопожатии. */
    val role: PakeRole,
    /** Идентификатор своего устройства. */
    private val localDeviceId: ByteArray,
    /** Максимальное число попыток ввода кода в рамках сессии. */
    val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    /** Таймаут сессии в миллисекундах. */
    val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    /** Источник времени. */
    private val clock: TimeSource = SystemTimeSource,
    /** Источник случайных чисел. */
    private val random: RandomSource = secureRandomSource(),
    /** Фабрика рукопожатия: подставляется в тестах. */
    private val handshakeFactory: (PairingCode) -> PakeHandshake = { code ->
        PakeHandshakeFactory.create(
            role = role,
            code = code,
            localDeviceId = localDeviceId,
            sessionNonce = random.nextBytes(PakeMessage.NONCE_SIZE),
        )
    },
) {

    init {
        require(maxAttempts > 0) { "Лимит попыток должен быть положительным" }
        require(timeoutMillis > 0) { "Таймаут сессии должен быть положительным" }
    }

    /** Число начатых попыток. */
    var attempts: Int = 0
        private set

    /** Число неудачных попыток (неверный код). */
    var failures: Int = 0
        private set

    /** Закрыта ли сессия. */
    var isClosed: Boolean = false
        private set

    /** Причина закрытия сессии, если она закрыта. */
    var closeReason: CloseReason? = null
        private set

    private var deadlineMillis: Long? = null

    private var handshake: PakeHandshake? = null

    private var sessionKey: ByteArray? = null

    /**
     * Число оставшихся попыток.
     */
    val remainingAttempts: Int get() = (maxAttempts - attempts).coerceAtLeast(0)

    /**
     * Истёк ли таймаут сессии.
     */
    val isExpired: Boolean
        get() {
            val deadline = deadlineMillis ?: return false
            return clock.nowMillis() >= deadline
        }

    /**
     * Общий ключ сессии.
     *
     * Доступен только после успешного подтверждения ключа партнёром.
     */
    val sharedKey: ByteArray? get() = sessionKey

    /**
     * Начинает попытку рукопожатия с заданным кодом.
     *
     * @param code код сопряжения.
     * @return первое сообщение, которое нужно отправить партнёру.
     * @throws PairingError.AttemptLimitExceeded если лимит попыток исчерпан.
     * @throws PairingError.SessionTimeout если сессия просрочена.
     */
    fun startAttempt(code: PairingCode): ByteArray {
        ensureActive()
        if (attempts >= maxAttempts) {
            close(CloseReason.AttemptLimitExceeded)
            throw PairingError.AttemptLimitExceeded(maxAttempts)
        }
        attempts++
        if (deadlineMillis == null) {
            deadlineMillis = clock.nowMillis() + timeoutMillis
        }
        // Прежний рукопожатие уничтожается: его временные ключи больше
        // не нужны, и в памяти не должны оставаться.
        handshake?.destroy()
        val created = handshakeFactory(code)
        handshake = created
        return created.firstMessage()
    }

    /**
     * Обрабатывает сообщение партнёра.
     *
     * @param peerMessage входящее сообщение.
     * @return ответное сообщение либо `null`, если отвечать не нужно.
     * @throws PairingError.WrongCode если код сопряжения неверный.
     * @throws PairingError.SessionTimeout если сессия просрочена.
     */
    fun onPeerMessage(peerMessage: ByteArray): ByteArray? {
        ensureActive()
        val current = handshake ?: throw PairingError.SessionTimeout(timeoutMillis)
        return try {
            val response = current.onPeerMessage(peerMessage)
            val key = current.sharedKey
            if (key != null) {
                sessionKey?.fill(0)
                sessionKey = key.copyOf()
            }
            response
        } catch (error: PairingError.WrongCode) {
            failures++
            throw error
        }
    }

    /**
     * Проверяет, что сессия ещё может использоваться.
     *
     * @throws PairingError.SessionTimeout если сессия просрочена.
     * @throws PairingError.AttemptLimitExceeded если сессия закрыта из-за
     *   исчерпания лимита попыток.
     */
    fun ensureActive() {
        if (isClosed) {
            when (closeReason) {
                CloseReason.Timeout -> throw PairingError.SessionTimeout(timeoutMillis)
                CloseReason.AttemptLimitExceeded -> throw PairingError.AttemptLimitExceeded(maxAttempts)
                CloseReason.Closed -> throw IllegalStateException("Сессия сопряжения закрыта")
                null -> throw IllegalStateException("Сессия сопряжения закрыта")
            }
        }
        if (isExpired) {
            close(CloseReason.Timeout)
            throw PairingError.SessionTimeout(timeoutMillis)
        }
    }

    /**
     * Закрывает сессию и уничтожает временные ключи.
     */
    fun close(reason: CloseReason = CloseReason.Closed) {
        if (isClosed) return
        isClosed = true
        closeReason = reason
        handshake?.destroy()
        handshake = null
        sessionKey?.fill(0)
        sessionKey = null
    }

    /**
     * Строковое представление без кода и ключей.
     */
    override fun toString(): String =
        "PairingSession(role=$role, attempts=$attempts/$maxAttempts, closed=$isClosed)"

    /**
     * Причина закрытия сессии.
     */
    enum class CloseReason {

        /** Сессия закрыта по таймауту. */
        Timeout,

        /** Исчерпан лимит попыток ввода кода. */
        AttemptLimitExceeded,

        /** Сессия закрыта вручную. */
        Closed,
    }

    companion object {

        /**
         * Лимит попыток ввода кода в рамках одной сессии.
         *
         * Значение небольшое: перебор шестизначного кода онлайн должен быть
         * неприемлемо долгим.
         */
        const val DEFAULT_MAX_ATTEMPTS: Int = 5

        /**
         * Таймаут сессии сопряжения в миллисекундах (две минуты).
         */
        const val DEFAULT_TIMEOUT_MILLIS: Long = 120_000
    }
}
