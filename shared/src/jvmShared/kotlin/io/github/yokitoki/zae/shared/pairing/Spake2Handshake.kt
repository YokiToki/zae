package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.curves.P256Curve
import io.github.yokitoki.zae.shared.crypto.curves.P256Point
import io.github.yokitoki.zae.shared.crypto.curves.Sec1Codec
import java.math.BigInteger

/**
 * Рукопожатие SPAKE2 над P-256.
 *
 * Порядок сообщений:
 *
 * 1. инициатор и ответчик обмениваются приветствиями (идентификатор
 *    устройства и nonce сессии) — по ним обе стороны получают одинаковую
 *    соль и одинаковый пароль `w`;
 * 2. инициатор отправляет `T = wM + xG`, ответчик отвечает
 *    `S = wN + yG` вместе со своим подтверждением;
 * 3. инициатор проверяет подтверждение ответчика и отправляет своё.
 *
 * Несовпадение подтверждения означает неверный код сопряжения: в этом
 * случае бросается [PairingError.WrongCode], и канал не создаётся.
 */
internal class Spake2Handshake(
    override val role: PakeRole,
    private val code: PairingCode,
    private val localDeviceId: ByteArray,
    private val localNonce: ByteArray,
    private val ephemeralScalar: ByteArray? = null,
) : PakeHandshake {

    private var peerDeviceId: ByteArray? = null

    private var salt: ByteArray? = null

    private var passwordScalar: BigInteger? = null

    private var ownScalar: BigInteger? = null

    private var ownElement: P256Point? = null

    private var peerElementBytes: ByteArray? = null

    private var transcriptBytes: ByteArray? = null

    private var expectedConfirmation: ByteArray? = null

    private var key: ByteArray? = null

    override val sharedKey: ByteArray? get() = key

    override fun firstMessage(): ByteArray = PakeMessage.encodeHello(localDeviceId, localNonce)

    override fun onPeerMessage(peerMessage: ByteArray): ByteArray? {
        require(peerMessage.isNotEmpty()) { "Пустое сообщение" }
        return when (peerMessage[0]) {
            PakeMessage.TYPE_HELLO -> handleHello(peerMessage)
            PakeMessage.TYPE_ELEMENT -> handleElement(peerMessage)
            PakeMessage.TYPE_ELEMENT_WITH_CONFIRMATION -> handleElementWithConfirmation(peerMessage)
            PakeMessage.TYPE_CONFIRMATION -> handleConfirmation(peerMessage)
            else -> throw IllegalArgumentException("Неизвестный тип сообщения PAKE")
        }
    }

    override fun destroy() {
        key?.fill(0)
        key = null
        transcriptBytes?.fill(0)
        transcriptBytes = null
        expectedConfirmation?.fill(0)
        expectedConfirmation = null
        peerElementBytes?.fill(0)
        peerElementBytes = null
        ownScalar = null
        passwordScalar = null
    }

    private fun handleHello(message: ByteArray): ByteArray? {
        val (peerId, _) = PakeMessage.decodeHello(message)
            ?: throw IllegalArgumentException("Некорректное приветствие")
        peerDeviceId = peerId

        val initiatorId = if (role == PakeRole.Initiator) localDeviceId else peerId
        val responderId = if (role == PakeRole.Initiator) peerId else localDeviceId
        val sessionSalt = Spake2Engine.sessionSalt(initiatorId, responderId)
        salt = sessionSalt
        passwordScalar = Spake2Engine.derivePasswordScalar(code, sessionSalt)

        val scalar = ephemeralScalar?.let { fixed ->
            val value = BigInteger(1, fixed).mod(P256Curve.N)
            if (value.signum() == 0) BigInteger.ONE else value
        } ?: Spake2Engine.randomScalar()
        ownScalar = scalar
        ownElement = if (role == PakeRole.Initiator) {
            Spake2Engine.initiatorElement(passwordScalar!!, scalar)
        } else {
            Spake2Engine.responderElement(passwordScalar!!, scalar)
        }

        // Ответчик своё приветствие уже отправил в `firstMessage`, поэтому
        // в ответ на приветствие инициатора он ничего не возвращает.
        if (role == PakeRole.Initiator) {
            return PakeMessage.encodeElement(Sec1Codec.encodeUncompressed(ownElement!!))
        }
        return null
    }

    private fun handleElement(message: ByteArray): ByteArray? {
        check(role == PakeRole.Responder) { "Элемент группы получает только ответчик" }
        val elementBytes = PakeMessage.decodeElement(message)
            ?: throw IllegalArgumentException("Некорректный элемент группы")
        val peerElement = Sec1Codec.decode(elementBytes)
        check(!peerElement.isInfinity()) { "Нейтральный элемент не принимается" }
        check(P256Curve.isInPrimeOrderSubgroup(peerElement)) { "Элемент вне подгруппы простого порядка" }

        peerElementBytes = elementBytes
        val shared = buildSharedElement(peerElement)
        val transcript = buildTranscript(shared)
        transcriptBytes = transcript
        val confirmationKey = Spake2Engine.confirmationKey(transcript, salt!!)
        val confirmation = Spake2Engine.confirmationMac(transcript, confirmationKey, role)
        // Ответчик заранее считает подтверждение инициатора: оно придёт
        // последним шагом и должно совпасть.
        expectedConfirmation = Spake2Engine.confirmationMac(transcript, confirmationKey, PakeRole.Initiator)

        return PakeMessage.encodeElementWithConfirmation(
            element = Sec1Codec.encodeUncompressed(ownElement!!),
            confirmation = confirmation,
        )
    }

    private fun handleElementWithConfirmation(message: ByteArray): ByteArray? {
        check(role == PakeRole.Initiator) { "Элемент с подтверждением получает только инициатор" }
        val (elementBytes, peerConfirmation) = PakeMessage.decodeElementWithConfirmation(message)
            ?: throw IllegalArgumentException("Некорректное сообщение с подтверждением")
        val peerElement = Sec1Codec.decode(elementBytes)
        check(!peerElement.isInfinity()) { "Нейтральный элемент не принимается" }
        check(P256Curve.isInPrimeOrderSubgroup(peerElement)) { "Элемент вне подгруппы простого порядка" }

        peerElementBytes = elementBytes
        val shared = buildSharedElement(peerElement)
        val transcript = buildTranscript(shared)
        transcriptBytes = transcript
        val confirmationKey = Spake2Engine.confirmationKey(transcript, salt!!)
        val expected = Spake2Engine.confirmationMac(transcript, confirmationKey, PakeRole.Responder)
        if (!constantTimeEquals(expected, peerConfirmation)) {
            throw PairingError.WrongCode()
        }

        val ownConfirmation = Spake2Engine.confirmationMac(transcript, confirmationKey, PakeRole.Initiator)
        key = Spake2Engine.sessionKey(transcript, salt!!)
        return PakeMessage.encodeConfirmation(ownConfirmation)
    }

    private fun handleConfirmation(message: ByteArray): ByteArray? {
        check(role == PakeRole.Responder) { "Подтверждение получает только ответчик" }
        val peerConfirmation = PakeMessage.decodeConfirmation(message)
            ?: throw IllegalArgumentException("Некорректное подтверждение")
        val expected = expectedConfirmation
            ?: throw IllegalStateException("Подтверждение не было подготовлено")
        if (!constantTimeEquals(expected, peerConfirmation)) {
            throw PairingError.WrongCode()
        }
        key = Spake2Engine.sessionKey(transcriptBytes!!, salt!!)
        return null
    }

    private fun buildSharedElement(peerElement: P256Point): P256Point {
        val w = passwordScalar ?: throw IllegalStateException("Пароль не выведен")
        val scalar = ownScalar ?: throw IllegalStateException("Эфемерный секрет не создан")
        return if (role == PakeRole.Initiator) {
            Spake2Engine.sharedElementInitiator(scalar, w, peerElement)
        } else {
            Spake2Engine.sharedElementResponder(scalar, w, peerElement)
        }
    }

    private fun buildTranscript(shared: P256Point): ByteArray {
        val peerId = peerDeviceId ?: throw IllegalStateException("Идентификатор партнёра неизвестен")
        val initiatorId = if (role == PakeRole.Initiator) localDeviceId else peerId
        val responderId = if (role == PakeRole.Initiator) peerId else localDeviceId
        val s = if (role == PakeRole.Initiator) {
            peerElementBytes ?: throw IllegalStateException("Элемент ответчика неизвестен")
        } else {
            Sec1Codec.encodeUncompressed(ownElement!!)
        }
        val t = if (role == PakeRole.Initiator) {
            Sec1Codec.encodeUncompressed(ownElement!!)
        } else {
            peerElementBytes ?: throw IllegalStateException("Элемент инициатора неизвестен")
        }
        return Spake2Engine.transcript(
            initiatorId = initiatorId,
            responderId = responderId,
            s = s,
            t = t,
            k = Sec1Codec.encodeUncompressed(shared),
            w = Spake2Engine.encodeScalar(passwordScalar!!),
        )
    }

    private fun P256Point.isInfinity(): Boolean = this is P256Point.Infinity

    private fun constantTimeEquals(first: ByteArray, second: ByteArray): Boolean {
        if (first.size != second.size) return false
        var diff = 0
        for (i in first.indices) {
            diff = diff or (first[i].toInt() xor second[i].toInt())
        }
        return diff == 0
    }
}
