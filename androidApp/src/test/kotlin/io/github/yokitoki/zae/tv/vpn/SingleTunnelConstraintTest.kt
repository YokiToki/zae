package io.github.yokitoki.zae.tv.vpn

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка ограничения «один системный туннель».
 *
 * Android разрешает приложению держать только один VPN-туннель. Второе
 * подключение должно отклоняться типизированной ошибкой, а работающий
 * туннель — продолжать работать: раньше сервис перед стартом останавливал
 * прежнюю сессию, и второе подключение молча заменяло собой первое.
 */
class SingleTunnelConstraintTest {

    /**
     * Первое подключение занимает единственный слот.
     */
    @Test
    fun firstTunnelOccupiesTheOnlySlot() {
        val guard = SingleTunnelGuard()

        assertFalse(guard.isActive)
        assertNull(guard.activeSessionId)

        guard.acquire("сессия-1")

        assertTrue(guard.isActive)
        assertEquals("сессия-1", guard.activeSessionId)
    }

    /**
     * Второе подключение отклоняется типизированной ошибкой.
     */
    @Test
    fun secondTunnelIsRejectedWithTypedError() {
        val guard = SingleTunnelGuard()
        guard.acquire("сессия-1")

        val error = assertFailsWith<SingleSystemTunnelError> {
            guard.requireAvailable()
        }

        assertEquals("сессия-1", error.activeSessionId)
    }

    /**
     * Работающий туннель не трогается: после отклонения второго
     * подключения первый остаётся в реестре.
     */
    @Test
    fun existingTunnelKeepsWorkingAfterRejection() {
        val guard = SingleTunnelGuard()
        guard.acquire("сессия-1")

        assertFailsWith<SingleSystemTunnelError> {
            guard.acquire("сессия-2")
        }

        assertEquals("сессия-1", guard.activeSessionId)
    }

    /**
     * Освобождает слот только та сессия, которая его занимала.
     */
    @Test
    fun onlyOwningSessionReleasesTheSlot() {
        val guard = SingleTunnelGuard()
        guard.acquire("сессия-1")

        guard.release("сессия-2")

        assertTrue(guard.isActive)
        assertEquals("сессия-1", guard.activeSessionId)

        guard.release("сессия-1")

        assertFalse(guard.isActive)
        assertNull(guard.activeSessionId)
    }

    /**
     * После остановки туннель можно поднять снова.
     */
    @Test
    fun tunnelCanBeStartedAgainAfterStop() {
        val guard = SingleTunnelGuard()
        guard.acquire("сессия-1")
        guard.release("сессия-1")

        guard.requireAvailable()
        guard.acquire("сессия-2")

        assertEquals("сессия-2", guard.activeSessionId)
    }

    /**
     * Текст ошибки объясняет пользователю, что произошло.
     */
    @Test
    fun typedErrorExplainsTheReason() {
        val error = SingleSystemTunnelError("сессия-1")

        assertTrue(error.message!!.contains("туннель"))
        assertEquals("сессия-1", error.activeSessionId)
    }
}
