package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки обработки запросов аутентификации.
 */
class AuthFlowTest {

    @Test
    fun `запрос логина и пароля переводит сессию в ожидание ответа`() = runTest {
        val (engine, driver) = testEngine()
        val profile = EngineTestSupport.profile()

        val sessionId = engine.connect(profile, EngineTestSupport.CONFIG)
        driver.emit(
            sessionId.value,
            CoreEvent.AuthRequired(
                challenge = "Введите логин и пароль",
                dynamic = false,
                wantsUsername = true,
                wantsPassword = true,
                isStatic = false,
            ),
        )

        engine.pollOnce()

        val session = engine.session(sessionId)
        assertNotNull(session)
        assertEquals(TunnelState.AUTHENTICATING, session.state)
        assertTrue(session.authChallenge is AuthChallenge.UsernamePassword)
        assertTrue(session.awaitsAuthentication)
    }

    @Test
    fun `ответ логином и паролем передаётся ядру`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        engine.respondToAuth(
            sessionId,
            AuthResponse.Credentials(username = "ivan", password = "secret"),
        )

        assertEquals(1, driver.credentials.size)
        assertEquals("ivan", driver.credentials.first().second)
        assertEquals("secret", driver.credentials.first().third)
    }

    @Test
    fun `ответ одноразовым кодом передаётся ядру`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        engine.respondToAuth(sessionId, AuthResponse.DynamicCode(code = "123456"))

        assertEquals(1, driver.challengeResponses.size)
        assertEquals("123456", driver.challengeResponses.first().second)
    }

    @Test
    fun `ответ на статический вопрос передаётся ядру`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )

        engine.respondToAuth(sessionId, AuthResponse.StaticAnswer(answer = "ответ"))

        assertEquals("ответ", driver.challengeResponses.first().second)
    }

    @Test
    fun `успешный ответ снимает состояние ожидания`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )
        driver.emit(
            sessionId.value,
            CoreEvent.AuthRequired(
                challenge = "Введите пароль",
                dynamic = false,
                wantsUsername = false,
                wantsPassword = true,
                isStatic = false,
            ),
        )
        engine.pollOnce()

        engine.respondToAuth(sessionId, AuthResponse.Credentials(username = "ivan", password = "s"))
        driver.emit(sessionId.value, CoreEvent.StateChanged(TunnelState.CONNECTED))
        engine.pollOnce()

        val session = engine.session(sessionId)
        assertNotNull(session)
        assertEquals(TunnelState.CONNECTED, session.state)
    }

    @Test
    fun `отмена аутентификации переводит сессию в ошибку`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )
        driver.emit(
            sessionId.value,
            CoreEvent.AuthRequired(
                challenge = "Введите пароль",
                dynamic = false,
                wantsUsername = false,
                wantsPassword = true,
                isStatic = false,
            ),
        )
        engine.pollOnce()

        engine.cancelAuth(sessionId)

        val session = engine.session(sessionId)
        assertNotNull(session)
        assertEquals(TunnelState.ERROR, session.state)
        assertNotNull(session.errorMessage)
        assertNull(session.authChallenge)
        assertEquals(listOf(sessionId.value), driver.cancelledAuth)
    }

    @Test
    fun `динамический запрос распознаётся как одноразовый код`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )
        driver.emit(
            sessionId.value,
            CoreEvent.AuthRequired(
                challenge = "Код из сообщения",
                dynamic = true,
                wantsUsername = false,
                wantsPassword = false,
                isStatic = false,
            ),
        )

        engine.pollOnce()

        val challenge = engine.session(sessionId)?.authChallenge
        assertTrue(challenge is AuthChallenge.DynamicChallenge)
    }

    @Test
    fun `статический запрос распознаётся как ответ на вопрос`() = runTest {
        val (engine, driver) = testEngine()
        val sessionId = engine.connect(
            EngineTestSupport.profile(),
            EngineTestSupport.CONFIG,
        )
        driver.emit(
            sessionId.value,
            CoreEvent.AuthRequired(
                challenge = "Назовите ваш город",
                dynamic = false,
                wantsUsername = false,
                wantsPassword = false,
                isStatic = true,
            ),
        )

        engine.pollOnce()

        val challenge = engine.session(sessionId)?.authChallenge
        assertTrue(challenge is AuthChallenge.StaticChallenge)
    }
}
