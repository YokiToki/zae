package io.github.yokitoki.zae.shared.domain

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки модели запроса аутентификации.
 */
class AuthChallengeTest {

    private val json = Json { encodeDefaults = true }

    @Test
    fun `запрос логина и пароля сохраняет все поля`() {
        val challenge = AuthChallenge.UsernamePassword(
            prompt = "Введите логин",
            passwordPrompt = "Введите пароль",
            rememberUsername = true,
        )

        val restored = json.decodeFromString<AuthChallenge>(json.encodeToString<AuthChallenge>(challenge))

        assertEquals(challenge, restored)
        assertTrue(restored.requiresUsername)
        assertTrue(!restored.isDynamic)
    }

    @Test
    fun `динамический запрос сохраняет длину кода и маскирование`() {
        val challenge = AuthChallenge.DynamicChallenge(
            prompt = "Код из сообщения",
            codeLength = 8,
            masked = false,
        )

        val restored = json.decodeFromString<AuthChallenge>(json.encodeToString<AuthChallenge>(challenge))

        assertEquals(challenge, restored)
        assertTrue(restored.isDynamic)
        assertTrue(!restored.requiresUsername)
    }

    @Test
    fun `статический запрос сохраняет все поля`() {
        val challenge = AuthChallenge.StaticChallenge(
            prompt = "Ответ на вопрос",
            echo = true,
        )

        val restored = json.decodeFromString<AuthChallenge>(json.encodeToString<AuthChallenge>(challenge))

        assertEquals(challenge, restored)
        assertTrue(!restored.isDynamic)
    }

    @Test
    fun `тип запроса определяется по признакам ядра`() {
        assertTrue(
            json.decodeFromString<AuthChallenge>(
                json.encodeToString<AuthChallenge>(
                    AuthChallenge.from(
                        prompt = "Код",
                        wantsUsername = false,
                        wantsPassword = false,
                        isDynamic = true,
                        isStatic = false,
                    ),
                ),
            ) is AuthChallenge.DynamicChallenge,
        )

        assertTrue(
            json.decodeFromString<AuthChallenge>(
                json.encodeToString<AuthChallenge>(
                    AuthChallenge.from(
                        prompt = "Вопрос",
                        wantsUsername = false,
                        wantsPassword = false,
                        isDynamic = false,
                        isStatic = true,
                    ),
                ),
            ) is AuthChallenge.StaticChallenge,
        )

        assertTrue(
            json.decodeFromString<AuthChallenge>(
                json.encodeToString<AuthChallenge>(
                    AuthChallenge.from(
                        prompt = "Логин",
                        wantsUsername = true,
                        wantsPassword = true,
                        isDynamic = false,
                        isStatic = false,
                    ),
                ),
            ) is AuthChallenge.UsernamePassword,
        )
    }

    @Test
    fun `сервер может потребовать только пароль`() {
        // Некоторые серверы просят только пароль: логин при этом уже
        // известен. В такой ситуации поле логина не показывается.
        val challenge = AuthChallenge.from(
            prompt = "Введите пароль",
            wantsUsername = false,
            wantsPassword = true,
            isDynamic = false,
            isStatic = false,
        )

        assertTrue(challenge is AuthChallenge.UsernamePassword)
        assertTrue(!challenge.requiresUsername)
    }

    @Test
    fun `ответ пользователя сериализуется без потери полей`() {
        val credentials = AuthResponse.Credentials(username = "user", password = "secret")
        assertEquals(
            credentials,
            json.decodeFromString<AuthResponse>(json.encodeToString<AuthResponse>(credentials)),
        )

        val code = AuthResponse.DynamicCode(code = "123456")
        assertEquals(code, json.decodeFromString<AuthResponse>(json.encodeToString<AuthResponse>(code)))

        val answer = AuthResponse.StaticAnswer(answer = "ответ")
        assertEquals(answer, json.decodeFromString<AuthResponse>(json.encodeToString<AuthResponse>(answer)))
    }
}
