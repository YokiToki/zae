package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.DomainError
import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки жизненного цикла сессии.
 */
class SessionLifecycleTest {

    @Test
    fun `подключение создаёт сессию в состоянии соединения`() = runTest {
        val (engine, driver) = testEngine()

        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        val session = engine.session(sessionId)
        assertNotNull(session)
        assertEquals(TunnelState.CONNECTING, session.state)
        assertEquals(EngineTestSupport.CONFIG, driver.createdConfigs[sessionId.value])
    }

    @Test
    fun `отключение останавливает сессию и убирает её из списка`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        engine.disconnect(sessionId)

        assertEquals(listOf(sessionId.value), driver.stoppedSessions)
        assertNull(engine.session(sessionId))
        assertTrue(engine.sessions.value.isEmpty())
    }

    @Test
    fun `повторное подключение после отключения проходит без ошибок`() = runTest {
        val (engine, driver) = testEngine()
        val profile = EngineTestSupport.profile()

        val first = engine.connect(profile, EngineTestSupport.CONFIG)
        engine.disconnect(first)
        val second = engine.connect(profile, EngineTestSupport.CONFIG)

        assertTrue(first != second)
        assertEquals(2, driver.sessions.size)
        assertEquals(TunnelState.CONNECTING, engine.session(second)?.state)
    }

    @Test
    fun `событие подключения переводит сессию в рабочее состояние`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        driver.emit(sessionId.value, CoreEvent.StateChanged(TunnelState.CONNECTED))
        driver.emit(
            sessionId.value,
            CoreEvent.Stats(TunnelStats(bytesIn = 10, bytesOut = 20)),
        )
        engine.pollOnce()

        val session = engine.session(sessionId)
        assertNotNull(session)
        assertEquals(TunnelState.CONNECTED, session.state)
        assertEquals(10, session.stats.bytesIn)
        assertTrue(session.state.isActive)
    }

    @Test
    fun `ошибка ядра переводит сессию в состояние ошибки`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        driver.emit(sessionId.value, CoreEvent.Failure("Сервер недоступен"))
        engine.pollOnce()

        val session = engine.session(sessionId)
        assertNotNull(session)
        assertEquals(TunnelState.ERROR, session.state)
        assertEquals("Сервер недоступен", session.errorMessage)
    }

    @Test
    fun `второй полный туннель отклоняется типизированной ошибкой`() = runTest {
        val (engine, driver) = testEngine()
        val full = EngineTestSupport.profile(id = "full", full = true)

        engine.connect(full, EngineTestSupport.CONFIG)

        val error = assertFailsWith<DomainError.MultipleFullTunnelError> {
            engine.connect(
                EngineTestSupport.profile(id = "full-2", full = true),
                EngineTestSupport.CONFIG,
            )
        }

        assertEquals("full", error.activeProfileId.value)
        // Второй сессии не создано: рабочий туннель не тронут.
        assertEquals(1, driver.sessions.size)
    }

    @Test
    fun `раздельный туннель поднимается вместе с полным`() = runTest {
        val (engine, driver) = testEngine()

        engine.connect(
            EngineTestSupport.profile(id = "full", full = true),
            EngineTestSupport.CONFIG,
        )
        engine.connect(
            EngineTestSupport.profile(id = "split", full = false),
            EngineTestSupport.CONFIG,
        )

        assertEquals(2, driver.sessions.size)
    }

    @Test
    fun `после отключения полного туннеля можно поднять новый`() = runTest {
        val (engine, _) = testEngine()
        val first = engine.connect(
            EngineTestSupport.profile(id = "full-1", full = true),
            EngineTestSupport.CONFIG,
        )

        engine.disconnect(first)

        val second = engine.connect(
            EngineTestSupport.profile(id = "full-2", full = true),
            EngineTestSupport.CONFIG,
        )

        assertNotNull(engine.session(second))
    }

    @Test
    fun `сессия находится по профилю`() = runTest {
        val (engine, _) = testEngine()
        val profile = EngineTestSupport.profile(id = "profile-7")

        val sessionId = engine.connect(profile, EngineTestSupport.CONFIG)

        assertEquals(sessionId, engine.sessionOf(profile.id)?.id)
    }
}
