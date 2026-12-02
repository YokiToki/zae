package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки восстановления состояния сессий.
 */
class RestoreStateTest {

    @Test
    fun `восстановление возвращает состояние работающего туннеля`() = runTest {
        val (engine, driver) = testEngine()
        // Сессия появилась в ядре, но интерфейс о ней не знает: так выглядит
        // перезапуск процесса приложения при живом туннеле.
        driver.sessions["session-1"] = "profile-1"
        driver.states["session-1"] = TunnelState.CONNECTED
        driver.stats["session-1"] = TunnelStats(bytesIn = 100, bytesOut = 200)

        val restored = engine.restoreState()

        assertEquals(1, restored.size)
        assertEquals(TunnelState.CONNECTED, restored.first().state)
        assertEquals(100, restored.first().stats.bytesIn)
        assertEquals("profile-1", restored.first().profileId.value)
    }

    @Test
    fun `восстановление не создаёт новых сессий`() = runTest {
        val (engine, driver) = testEngine()
        driver.sessions["session-1"] = "profile-1"
        driver.states["session-1"] = TunnelState.CONNECTED

        engine.restoreState()

        assertTrue(driver.sessions.size == 1)
        assertTrue(driver.stoppedSessions.isEmpty())
    }

    @Test
    fun `восстановление не инициирует подключение`() = runTest {
        val (engine, driver) = testEngine()
        driver.sessions["session-1"] = "profile-1"
        driver.states["session-1"] = TunnelState.CONNECTING

        engine.restoreState()

        // Ни одной новой сессии не создано: конфигурация не передавалась ядру.
        assertTrue(driver.createdConfigs.isEmpty())
        assertEquals(1, driver.sessions.size)
    }

    @Test
    fun `после восстановления список сессий содержит туннель`() = runTest {
        val (engine, driver) = testEngine()
        driver.sessions["session-1"] = "profile-1"
        driver.states["session-1"] = TunnelState.CONNECTED

        engine.restoreState()

        assertEquals(1, engine.sessions.value.size)
        assertEquals(TunnelState.CONNECTED, engine.sessions.value.first().state)
    }

    @Test
    fun `восстановление при пустом ядре возвращает пустой список`() = runTest {
        val (engine, _) = testEngine()

        val restored = engine.restoreState()

        assertTrue(restored.isEmpty())
        assertTrue(engine.sessions.value.isEmpty())
    }

    @Test
    fun `восстановление не сбрасывает счётчики в ноль`() = runTest {
        val (engine, driver) = testEngine()
        driver.sessions["session-1"] = "profile-1"
        driver.states["session-1"] = TunnelState.CONNECTED
        driver.stats["session-1"] = TunnelStats(bytesIn = 4096, bytesOut = 8192)

        val restored = engine.restoreState()

        assertEquals(4096, restored.first().stats.bytesIn)
        assertEquals(8192, restored.first().stats.bytesOut)
    }
}
