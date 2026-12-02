package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка таймаута сессии сопряжения.
 *
 * Время передаётся в сессию снаружи, поэтому таймаут проверяется без
 * реального ожидания.
 */
class PakeTimeoutTest {

    @Test
    fun `после таймаута handshake нельзя завершить`() {
        val clock = FakeClock()
        val handshake = FakeHandshake(PakeRole.Initiator)
        val session = session(clock, handshake)

        session.startAttempt(PairingCode("427319"))
        clock.advance(1_000)

        assertFailsWith<PairingError.SessionTimeout> {
            session.onPeerMessage(byteArrayOf(1, 2, 3))
        }
        assertTrue(session.isClosed)
    }

    @Test
    fun `после таймаута сессия не принимает новые попытки`() {
        val clock = FakeClock()
        val handshake = FakeHandshake(PakeRole.Initiator)
        val session = session(clock, handshake)

        session.startAttempt(PairingCode("427319"))
        clock.advance(1_000)

        assertFailsWith<PairingError.SessionTimeout> {
            session.startAttempt(PairingCode("427319"))
        }
    }

    @Test
    fun `по истечении таймаута временные ключи уничтожаются`() {
        val clock = FakeClock()
        val handshake = FakeHandshake(PakeRole.Initiator)
        val session = session(clock, handshake)

        session.startAttempt(PairingCode("427319"))
        clock.advance(1_000)
        assertFailsWith<PairingError.SessionTimeout> {
            session.onPeerMessage(byteArrayOf(1, 2, 3))
        }

        assertTrue(handshake.destroyed)
        assertNull(session.sharedKey)
        assertEquals(PairingSession.CloseReason.Timeout, session.closeReason)
    }

    @Test
    fun `до истечения таймаута сессия работает`() {
        val clock = FakeClock()
        val handshake = FakeHandshake(PakeRole.Initiator)
        val session = session(clock, handshake)

        session.startAttempt(PairingCode("427319"))
        clock.advance(999)

        assertFalse(session.isExpired)
        session.onPeerMessage(byteArrayOf(1, 2, 3))
        assertFalse(session.isClosed)
    }

    @Test
    fun `таймаут отсчитывается от начала первой попытки`() {
        val clock = FakeClock()
        val handshake = FakeHandshake(PakeRole.Initiator)
        val session = session(clock, handshake)

        clock.advance(5_000)
        session.startAttempt(PairingCode("427319"))

        clock.advance(999)
        assertFalse(session.isExpired)
        clock.advance(1)
        assertTrue(session.isExpired)
    }

    private fun session(clock: FakeClock, handshake: PakeHandshake): PairingSession = PairingSession(
        role = PakeRole.Initiator,
        localDeviceId = PakeTestSupport.deviceId(0),
        timeoutMillis = 1_000,
        clock = clock,
        handshakeFactory = { handshake },
    )

    /**
     * Управляемый источник времени: тест не ждёт реального таймаута.
     */
    private class FakeClock : TimeSource {

        private var now: Long = 0

        override fun nowMillis(): Long = now

        fun advance(millis: Long) {
            now += millis
        }
    }
}
