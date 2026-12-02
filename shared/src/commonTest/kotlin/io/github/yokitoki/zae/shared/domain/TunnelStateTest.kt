package io.github.yokitoki.zae.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки правил переходов между состояниями туннеля.
 */
class TunnelStateTest {

    @Test
    fun `перебор всех состояний покрыт`() {
        val states = TunnelState.entries

        assertEquals(6, states.size)
        assertTrue(states.containsAll(TunnelState.entries.toSet()))
    }

    @Test
    fun `допустимые переходы разрешены`() {
        val allowed = listOf(
            TunnelState.IDLE to TunnelState.CONNECTING,
            TunnelState.CONNECTING to TunnelState.AUTHENTICATING,
            TunnelState.CONNECTING to TunnelState.CONNECTED,
            TunnelState.AUTHENTICATING to TunnelState.CONNECTED,
            TunnelState.CONNECTED to TunnelState.DISCONNECTING,
            TunnelState.DISCONNECTING to TunnelState.IDLE,
            TunnelState.ERROR to TunnelState.IDLE,
            TunnelState.ERROR to TunnelState.CONNECTING,
        )

        allowed.forEach { (from, to) ->
            assertTrue(
                TunnelStateMachine.canTransition(from, to),
                "Переход $from → $to должен быть разрешён",
            )
            assertEquals(to, TunnelStateMachine.transition(from, to))
        }
    }

    @Test
    fun `недопустимые переходы отклоняются`() {
        val forbidden = listOf(
            TunnelState.IDLE to TunnelState.CONNECTED,
            TunnelState.IDLE to TunnelState.AUTHENTICATING,
            TunnelState.CONNECTED to TunnelState.AUTHENTICATING,
            TunnelState.CONNECTED to TunnelState.IDLE,
            TunnelState.DISCONNECTING to TunnelState.CONNECTED,
            TunnelState.AUTHENTICATING to TunnelState.IDLE,
        )

        forbidden.forEach { (from, to) ->
            assertFalse(
                TunnelStateMachine.canTransition(from, to),
                "Переход $from → $to не должен быть разрешён",
            )
            assertNull(TunnelStateMachine.transition(from, to))
        }
    }

    @Test
    fun `повторное событие в том же состоянии разрешено`() {
        assertTrue(TunnelStateMachine.canTransition(TunnelState.CONNECTED, TunnelState.CONNECTED))
        assertEquals(
            TunnelState.CONNECTED,
            TunnelStateMachine.transition(TunnelState.CONNECTED, TunnelState.CONNECTED),
        )
    }

    @Test
    fun `признаки состояния соответствуют ожиданиям`() {
        assertTrue(TunnelState.CONNECTED.isActive)
        assertFalse(TunnelState.CONNECTING.isActive)
        assertFalse(TunnelState.ERROR.isActive)

        assertTrue(TunnelState.IDLE.isSettled)
        assertTrue(TunnelState.ERROR.isSettled)
        assertFalse(TunnelState.CONNECTED.isSettled)
    }
}
