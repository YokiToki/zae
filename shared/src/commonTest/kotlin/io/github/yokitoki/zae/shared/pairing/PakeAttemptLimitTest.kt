package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка лимита попыток ввода кода.
 *
 * Шестизначный код можно перебирать онлайн, поэтому число попыток в
 * рамках одной сессии ограничено. После исчерпания лимита сессия
 * закрывается, временные ключи уничтожаются, а для нового сопряжения
 * требуется новый запуск.
 */
class PakeAttemptLimitTest {

    @Test
    fun `после лимита попыток сессия закрывается`() {
        val handshake = FakeHandshake(PakeRole.Responder)
        val session = session(handshake, maxAttempts = 3)

        repeat(3) {
            session.startAttempt(PairingCode("427319"))
        }

        assertEquals(3, session.attempts)
        assertEquals(0, session.remainingAttempts)
        assertFalse(session.isClosed)

        assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.startAttempt(PairingCode("427319"))
        }

        assertTrue(session.isClosed)
        assertEquals(PairingSession.CloseReason.AttemptLimitExceeded, session.closeReason)
    }

    @Test
    fun `после лимита временные ключи уничтожаются`() {
        val handshake = FakeHandshake(PakeRole.Responder)
        val session = session(handshake, maxAttempts = 1)

        session.startAttempt(PairingCode("427319"))
        assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.startAttempt(PairingCode("427319"))
        }

        assertTrue(handshake.destroyed)
        assertNull(session.sharedKey)
    }

    @Test
    fun `после закрытия сессия не принимает сообщения`() {
        val handshake = FakeHandshake(PakeRole.Responder)
        val session = session(handshake, maxAttempts = 1)

        session.startAttempt(PairingCode("427319"))
        assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.startAttempt(PairingCode("427319"))
        }

        assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.onPeerMessage(byteArrayOf(1, 2, 3))
        }
    }

    @Test
    fun `по умолчанию допускается пять попыток`() {
        val handshake = FakeHandshake(PakeRole.Responder)
        val session = session(handshake)

        assertEquals(PairingSession.DEFAULT_MAX_ATTEMPTS, session.maxAttempts)
        assertEquals(5, session.maxAttempts)

        repeat(5) {
            session.startAttempt(PairingCode("427319"))
        }
        assertEquals(5, session.attempts)
        assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.startAttempt(PairingCode("427319"))
        }
    }

    @Test
    fun `ошибка лимита не содержит код сопряжения`() {
        val handshake = FakeHandshake(PakeRole.Responder)
        val session = session(handshake, maxAttempts = 1)
        session.startAttempt(PairingCode("427319"))

        val error = assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.startAttempt(PairingCode("427319"))
        }
        assertTrue(!error.message.orEmpty().contains("427319"))
    }

    private fun session(
        handshake: PakeHandshake,
        maxAttempts: Int = PairingSession.DEFAULT_MAX_ATTEMPTS,
    ): PairingSession = PairingSession(
        role = PakeRole.Responder,
        localDeviceId = PakeTestSupport.deviceId(0),
        maxAttempts = maxAttempts,
        clock = { 0L },
        handshakeFactory = { handshake },
    )
}
