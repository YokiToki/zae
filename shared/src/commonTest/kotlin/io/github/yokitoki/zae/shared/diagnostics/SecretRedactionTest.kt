package io.github.yokitoki.zae.shared.diagnostics

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки маскирования секретов в логах и отчётах.
 */
class SecretRedactionTest {

    @Test
    fun `пароль в строке параметров скрывается`() {
        val redacted = SecretRedactor.redact("password=superSecret123")

        assertFalse(redacted.contains("superSecret123"))
        assertTrue(redacted.contains(SecretRedactor.MASK))
    }

    @Test
    fun `логин и пароль скрываются`() {
        val redacted = SecretRedactor.redact("auth-user-pass: user=ivan password=hunter2")

        assertFalse(redacted.contains("hunter2"))
    }

    @Test
    fun `известный секрет скрывается целиком`() {
        val redacted = SecretRedactor.redact(
            "пользователь ввёл код 654321",
            knownSecrets = listOf("654321"),
        )

        assertFalse(redacted.contains("654321"))
        assertTrue(redacted.contains(SecretRedactor.MASK))
    }

    @Test
    fun `токен аутентификации скрывается`() {
        val redacted = SecretRedactor.redact("auth-token AAAABBBBCCCC")

        assertFalse(redacted.contains("AAAABBBBCCCC"))
    }

    @Test
    fun `приватный ключ скрывается целиком`() {
        val redacted = SecretRedactor.redact(
            """
            -----BEGIN PRIVATE KEY-----
            MIIEvQIBADANBgkqhkiG9w0BAQEFAASC
            -----END PRIVATE KEY-----
            """.trimIndent(),
        )

        assertFalse(redacted.contains("MIIEvQIBADANBgkqhkiG9w0BAQEFAASC"))
        assertTrue(redacted.contains(SecretRedactor.MASK))
    }

    @Test
    fun `пароль в адресе подключения скрывается`() {
        val redacted = SecretRedactor.redact("connect to vpn://ivan:secretpass@example.com")

        assertFalse(redacted.contains("secretpass"))
    }

    @Test
    fun `секрет в командной строке скрывается`() {
        val redacted = SecretRedactor.redact("openvpn --password verysecret config.ovpn")

        assertFalse(redacted.contains("verysecret"))
    }

    @Test
    fun `обычный текст не меняется`() {
        val text = "Туннель поднят, адрес 10.8.0.2, MTU 1500"

        assertTrue(SecretRedactor.redact(text) == text)
    }

    @Test
    fun `список строк маскируется целиком`() {
        val redacted = SecretRedactor.redactAll(
            listOf("password=secret1", "обычная строка", "token: secret2"),
        )

        assertFalse(redacted.any { it.contains("secret1") })
        assertFalse(redacted.any { it.contains("secret2") })
        assertTrue(redacted[1] == "обычная строка")
    }

    @Test
    fun `пустой секрет игнорируется`() {
        val redacted = SecretRedactor.redact("обычный текст", knownSecrets = listOf("", "  "))

        assertTrue(redacted == "обычный текст")
    }
}
