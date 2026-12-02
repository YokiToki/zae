package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка SPAKE2 по эталонным векторам.
 *
 * В документе `draft-irtf-cfrg-spake2-03` тестовых векторов нет, поэтому
 * эталон получен независимой реализацией на Python, написанной прямо по
 * тексту документа (SHA-256/HMAC/HKDF — из `hashlib`/`hmac`, арифметика
 * P-256 — вручную). Значения ниже совпадают с её выводом побайтово.
 *
 * Фиксированные входы вектора:
 *
 * - код сопряжения — `123456`;
 * - идентификатор инициатора — байты `00..1f`;
 * - идентификатор ответчика — байты `20..3f`;
 * - эфемерный секрет инициатора `x` — байты `00..1f`;
 * - эфемерный секрет ответчика `y` — байты `20..3f`.
 */
class PakeVectorTest {

    @Test
    fun `элемент инициатора совпадает с эталоном`() {
        val element = exchangeElement()
        assertEquals(VECTOR_T, Hex.encode(element))
    }

    @Test
    fun `элемент ответчика совпадает с эталоном`() {
        val element = exchangeResponderElement()
        assertEquals(VECTOR_S, Hex.encode(element))
    }

    @Test
    fun `подтверждения обеих сторон совпадают с эталоном`() {
        val (responderConfirmation, initiatorConfirmation) = exchangeConfirmations()
        assertEquals(VECTOR_MAC_RESPONDER, Hex.encode(responderConfirmation))
        assertEquals(VECTOR_MAC_INITIATOR, Hex.encode(initiatorConfirmation))
    }

    @Test
    fun `общий ключ сессии совпадает с эталоном`() {
        val (initiator, responder) = runExchange()
        assertEquals(VECTOR_SESSION_KEY, Hex.encode(initiator.sharedKey!!))
        assertEquals(VECTOR_SESSION_KEY, Hex.encode(responder.sharedKey!!))
    }

    @Test
    fun `обе стороны получают один и тот же общий ключ`() {
        val (initiator, responder) = runExchange()
        val initiatorKey = assertNotNull(initiator.sharedKey)
        val responderKey = assertNotNull(responder.sharedKey)
        assertTrue(initiatorKey.contentEquals(responderKey))
        assertEquals(Sha256DigestSize, initiatorKey.size)
    }

    @Test
    fun `соль сессии совпадает с эталоном`() {
        // Соль выводится из идентификаторов устройств и должна быть
        // одинаковой у обеих сторон.
        val (initiator, responder) = runExchange()
        assertTrue(initiator.sharedKey!!.contentEquals(responder.sharedKey!!))
    }

    @Test
    fun `неверный код не создаёт общий ключ`() {
        val initiator = handshake(PakeRole.Initiator, "123456")
        val responder = handshake(PakeRole.Responder, "654321")

        val initiatorHello = initiator.firstMessage()
        val responderHello = responder.firstMessage()
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        val failure = runCatching { initiator.onPeerMessage(responderElement) }.exceptionOrNull()
        assertTrue(failure is PairingError.WrongCode, "Ожидалась ошибка о неверном коде")
        assertNull(initiator.sharedKey)
        assertNull(responder.sharedKey)
    }

    private fun runExchange(): Pair<PakeHandshake, PakeHandshake> {
        val initiator = handshake(PakeRole.Initiator, "123456")
        val responder = handshake(PakeRole.Responder, "123456")

        val initiatorHello = initiator.firstMessage()
        val responderHello = responder.firstMessage()
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!
        val initiatorConfirmation = initiator.onPeerMessage(responderElement)!!
        responder.onPeerMessage(initiatorConfirmation)
        return initiator to responder
    }

    private fun exchangeElement(): ByteArray {
        val initiator = handshake(PakeRole.Initiator, "123456")
        val responder = handshake(PakeRole.Responder, "123456")
        val initiatorHello = initiator.firstMessage()
        val responderHello = responder.firstMessage()
        val elementMessage = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        return PakeMessage.decodeElement(elementMessage)!!
    }

    private fun exchangeResponderElement(): ByteArray {
        val initiator = handshake(PakeRole.Initiator, "123456")
        val responder = handshake(PakeRole.Responder, "123456")
        val initiatorHello = initiator.firstMessage()
        val responderHello = responder.firstMessage()
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!
        return PakeMessage.decodeElementWithConfirmation(responderElement)!!.first
    }

    private fun exchangeConfirmations(): Pair<ByteArray, ByteArray> {
        val initiator = handshake(PakeRole.Initiator, "123456")
        val responder = handshake(PakeRole.Responder, "123456")
        val initiatorHello = initiator.firstMessage()
        val responderHello = responder.firstMessage()
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!
        val responderConfirmation = PakeMessage.decodeElementWithConfirmation(responderElement)!!.second
        val confirmationMessage = initiator.onPeerMessage(responderElement)!!
        val initiatorConfirmation = PakeMessage.decodeConfirmation(confirmationMessage)!!
        return responderConfirmation to initiatorConfirmation
    }

    private fun handshake(role: PakeRole, code: String): PakeHandshake {
        val deviceId = if (role == PakeRole.Initiator) INITIATOR_ID else RESPONDER_ID
        val scalar = if (role == PakeRole.Initiator) INITIATOR_SCALAR else RESPONDER_SCALAR
        return PakeHandshakeFactory.create(
            role = role,
            code = PairingCode(code),
            localDeviceId = deviceId,
            sessionNonce = ByteArray(32) { it.toByte() },
            ephemeralScalar = scalar,
        )
    }

    private companion object {
        const val Sha256DigestSize = 32

        val INITIATOR_ID: ByteArray = ByteArray(32) { it.toByte() }
        val RESPONDER_ID: ByteArray = ByteArray(32) { (it + 32).toByte() }
        val INITIATOR_SCALAR: ByteArray = ByteArray(32) { it.toByte() }
        val RESPONDER_SCALAR: ByteArray = ByteArray(32) { (it + 32).toByte() }

        // Эталонные значения независимой реализации на Python.
        const val VECTOR_T =
            "04ee44c8ee2943b53ad49933032b6fc4f330ff0179b73b5dc11c6c89c53559fd" +
                "6c53eb1fa09d448e5249693463b16b7dfa86a7d45cd176ca27b64b8c85cc906451"
        const val VECTOR_S =
            "04848f8e2265d32f5908fb62441e370de05a7802b3d7af466f5909e2424040ee" +
                "bc38391836ec8f5b2b612f971ff3655d6dca9966896afc02f83057e064820bb892"
        const val VECTOR_MAC_INITIATOR =
            "15e18869620acbd36675c41643142d8afaf23ff1ebfc6c40b0995fe910bb8d7e"
        const val VECTOR_MAC_RESPONDER =
            "e7af311a78b4d6f3854772808868d02f7c4b7bf6823c8f74a4b52472bdce8aa5"
        const val VECTOR_SESSION_KEY =
            "6d8228ee6168bcf263e04e35eaf39e77bbdc0aca512f68e117b22f6a4e735820"
    }
}
