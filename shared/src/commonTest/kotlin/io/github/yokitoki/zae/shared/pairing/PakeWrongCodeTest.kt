package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка поведения при неверном коде сопряжения.
 *
 * Неверный код должен давать понятную ошибку и не приводить к созданию
 * защищённого канала.
 */
class PakeWrongCodeTest {

    @Test
    fun `инициатор получает понятную ошибку о неверном коде`() {
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        val initiatorHello = initiator.startAttempt(PairingCode("427319"))
        val responderHello = responder.startAttempt(PairingCode("000000"))
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        val error = assertFailsWith<PairingError.WrongCode> {
            initiator.onPeerMessage(responderElement)
        }
        assertEquals("Код сопряжения неверный", error.message)
    }

    @Test
    fun `ответчик получает понятную ошибку о неверном коде`() {
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        val initiatorHello = initiator.startAttempt(PairingCode("427319"))
        val responderHello = responder.startAttempt(PairingCode("000000"))
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        // Инициатор обнаруживает неверный код первым: его подтверждение
        // не совпадает с подтверждением ответчика.
        assertFailsWith<PairingError.WrongCode> {
            initiator.onPeerMessage(responderElement)
        }

        // Ответчик отвергает и подтверждение, не соответствующее его
        // собственному транскрипту.
        assertFailsWith<PairingError.WrongCode> {
            responder.onPeerMessage(PakeMessage.encodeConfirmation(ByteArray(PakeMessage.CONFIRMATION_SIZE)))
        }
        assertNull(responder.sharedKey)
    }

    @Test
    fun `при неверном коде общий ключ не создаётся`() {
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        val initiatorHello = initiator.startAttempt(PairingCode("427319"))
        val responderHello = responder.startAttempt(PairingCode("000000"))
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        assertFailsWith<PairingError.WrongCode> {
            initiator.onPeerMessage(responderElement)
        }

        assertNull(initiator.sharedKey)
        assertNull(responder.sharedKey)
    }

    @Test
    fun `неудачная попытка учитывается в сессии`() {
        val initiator = session(PakeRole.Initiator, PakeTestSupport.deviceId(0))
        val responder = session(PakeRole.Responder, PakeTestSupport.deviceId(64))

        val initiatorHello = initiator.startAttempt(PairingCode("427319"))
        val responderHello = responder.startAttempt(PairingCode("000000"))
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        assertFailsWith<PairingError.WrongCode> {
            initiator.onPeerMessage(responderElement)
        }

        assertEquals(1, initiator.failures)
        assertEquals(1, initiator.attempts)
    }

    @Test
    fun `ошибка не содержит код сопряжения`() {
        val error = assertFailsWith<PairingError.WrongCode> {
            throw PairingError.WrongCode()
        }
        assertTrue(!error.message.orEmpty().contains("427319"))
    }

    private fun session(role: PakeRole, deviceId: ByteArray): PairingSession =
        PairingSession(
            role = role,
            localDeviceId = deviceId,
            clock = { 0L },
        )
}
