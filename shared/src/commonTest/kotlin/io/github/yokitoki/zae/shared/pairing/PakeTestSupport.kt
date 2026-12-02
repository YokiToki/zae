package io.github.yokitoki.zae.shared.pairing

/**
 * Общие заготовки для тестов сопряжения.
 */
internal object PakeTestSupport {

    /**
     * Детерминированный идентификатор устройства.
     */
    fun deviceId(seed: Int): ByteArray = ByteArray(32) { ((it + seed) and 0xFF).toByte() }

    /**
     * Детерминированный nonce сессии.
     */
    fun nonce(seed: Int): ByteArray = ByteArray(32) { ((it * 7 + seed) and 0xFF).toByte() }

    /**
     * Прогоняет полный обмен между двумя сессиями.
     *
     * @param code код, одинаковый у обеих сторон.
     */
    fun exchange(initiator: PairingSession, responder: PairingSession, code: PairingCode) {
        val initiatorHello = initiator.startAttempt(code)
        val responderHello = responder.startAttempt(code)

        // Ответчик получает приветствие инициатора и отвечает своим
        // элементом только после того, как получит элемент инициатора.
        val initiatorElement = initiator.onPeerMessage(responderHello)
        responder.onPeerMessage(initiatorHello)

        val responderElement = responder.onPeerMessage(initiatorElement!!)
        val initiatorConfirmation = initiator.onPeerMessage(responderElement!!)
        responder.onPeerMessage(initiatorConfirmation!!)
    }
}

/**
 * Рукопожатие-заглушка: нужна там, где проверяется состояние сессии, а не
 * сама криптография.
 */
internal class FakeHandshake(
    override val role: PakeRole,
    private val key: ByteArray? = null,
    private val failure: PairingError? = null,
) : PakeHandshake {

    var destroyed: Boolean = false
        private set

    override fun firstMessage(): ByteArray = byteArrayOf(1, 2, 3)

    override fun onPeerMessage(peerMessage: ByteArray): ByteArray? {
        failure?.let { throw it }
        return byteArrayOf(4, 5, 6)
    }

    override val sharedKey: ByteArray? get() = key

    override fun destroy() {
        destroyed = true
    }
}
