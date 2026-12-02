package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка успешного рукопожатия PAKE.
 */
class PakeHandshakeTest {

    @Test
    fun `обе стороны получают одинаковый общий ключ`() {
        val code = PairingCode("427319")
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        PakeTestSupport.exchange(initiator, responder, code)

        val initiatorKey = assertNotNull(initiator.sharedKey)
        val responderKey = assertNotNull(responder.sharedKey)
        assertTrue(initiatorKey.contentEquals(responderKey))
        assertEquals(32, initiatorKey.size)
    }

    @Test
    fun `общий ключ меняется вместе с кодом`() {
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))
        PakeTestSupport.exchange(initiator, responder, PairingCode("427319"))
        val first = assertNotNull(initiator.sharedKey)

        val otherInitiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val otherResponder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))
        PakeTestSupport.exchange(otherInitiator, otherResponder, PairingCode("427320"))
        val second = assertNotNull(otherInitiator.sharedKey)

        assertTrue(!first.contentEquals(second))
    }

    @Test
    fun `общий ключ зависит от идентификатора устройства`() {
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))
        PakeTestSupport.exchange(initiator, responder, PairingCode("427319"))
        val first = assertNotNull(initiator.sharedKey)

        val otherInitiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(1))
        val otherResponder = session(PakeRole.Responder, PakeTestSupport.deviceId(65))
        PakeTestSupport.exchange(otherInitiator, otherResponder, PairingCode("427319"))
        val second = assertNotNull(otherInitiator.sharedKey)

        assertTrue(!first.contentEquals(second))
    }

    @Test
    fun `сессия закрывается после успешного обмена`() {
        val code = PairingCode("427319")
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        PakeTestSupport.exchange(initiator, responder, code)

        assertEquals(1, initiator.attempts)
        assertEquals(1, responder.attempts)
        assertEquals(0, initiator.failures)
        assertEquals(0, responder.failures)
        assertNull(initiator.closeReason)
    }

    @Test
    fun `сообщения рукопожатия имеют ожидаемый формат`() {
        val code = PairingCode("427319")
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        val initiatorHello = initiator.startAttempt(code)
        val responderHello = responder.startAttempt(code)
        assertEquals(PakeMessage.TYPE_HELLO, initiatorHello[0])
        assertEquals(PakeMessage.TYPE_HELLO, responderHello[0])
        assertEquals(1 + PakeMessage.DEVICE_ID_SIZE + PakeMessage.NONCE_SIZE, initiatorHello.size)

        val (initiatorId, _) = PakeMessage.decodeHello(initiatorHello)!!
        assertTrue(initiatorId.contentEquals(PakeTestSupport.deviceId(0)))

        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        assertEquals(PakeMessage.TYPE_ELEMENT, initiatorElement[0])
        assertEquals(1 + PakeMessage.ELEMENT_SIZE, initiatorElement.size)

        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!
        assertEquals(PakeMessage.TYPE_ELEMENT_WITH_CONFIRMATION, responderElement[0])

        val confirmation = initiator.onPeerMessage(responderElement)!!
        assertEquals(PakeMessage.TYPE_CONFIRMATION, confirmation[0])
        assertEquals(1 + PakeMessage.CONFIRMATION_SIZE, confirmation.size)
    }

    @Test
    fun `ключ не появляется до подтверждения второй стороны`() {
        val code = PairingCode("427319")
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        val initiatorHello = initiator.startAttempt(code)
        val responderHello = responder.startAttempt(code)
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        // Ответчик ещё не получил подтверждение инициатора — ключа у него нет.
        assertNull(responder.sharedKey)
        assertNull(initiator.sharedKey)

        initiator.onPeerMessage(responderElement)
        assertNotNull(initiator.sharedKey)
    }

    @Test
    fun `одинаковый код у разных сессий даёт разные ключи`() {
        // Эфемерные секреты не переиспользуются: даже при одинаковом коде
        // ключи сессий различаются.
        val code = PairingCode("427319")
        val firstInitiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val firstResponder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))
        PakeTestSupport.exchange(firstInitiator, firstResponder, code)

        val secondInitiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val secondResponder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))
        PakeTestSupport.exchange(secondInitiator, secondResponder, code)

        assertTrue(
            !Hex.encode(assertNotNull(firstInitiator.sharedKey))
                .equals(Hex.encode(assertNotNull(secondInitiator.sharedKey))),
        )
    }

    private fun session(role: PakeRole, deviceId: ByteArray): PairingSession =
        PairingSession(
            role = role,
            localDeviceId = deviceId,
            clock = { 0L },
        )
}
