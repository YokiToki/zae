package io.github.yokitoki.zae.shared.diagnostics

import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.RemoteEndpoint
import io.github.yokitoki.zae.shared.domain.TransportProtocol
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки безопасности экспорта диагностических данных.
 */
class ExportSanityTest {

    private val profiles = listOf(
        ProfileMetadata(
            id = ProfileId("profile-1"),
            name = "Рабочий сервер",
            remotes = listOf(RemoteEndpoint("vpn.example.com", 1194, TransportProtocol.UDP)),
            protocol = TransportProtocol.UDP,
            ciphers = listOf("AES-256-GCM"),
            requiresAuth = true,
            hasStaticChallenge = true,
            routeCount = 2,
            configFileName = "profile-1.ovpn",
            importedAt = 1_700_000_000_000,
        ),
    )

    @Test
    fun `в экспорте нет полей с паролями и ключами`() {
        val json = DiagnosticsExporter().buildJson(profiles)

        listOf("password", "passwd", "secret", "token", "key", "private").forEach { field ->
            assertFalse(
                json.contains(field, ignoreCase = true),
                "Экспорт не должен содержать поле «$field»",
            )
        }
    }

    @Test
    fun `экспорт содержит метаданные профиля`() {
        val json = DiagnosticsExporter().buildJson(profiles)

        assertTrue(json.contains("Рабочий сервер"))
        assertTrue(json.contains("vpn.example.com"))
        assertTrue(json.contains("profile-1"))
    }

    @Test
    fun `секрет в заметках маскируется`() {
        val json = DiagnosticsExporter().buildJson(
            profiles = profiles,
            notes = listOf("пользователь ввёл password=verysecret"),
        )

        assertFalse(json.contains("verysecret"))
    }

    @Test
    fun `известный секрет маскируется в заметках`() {
        val json = DiagnosticsExporter().buildJson(
            profiles = profiles,
            notes = listOf("код 123456"),
            knownSecrets = listOf("123456"),
        )

        assertFalse(json.contains("123456"))
    }

    @Test
    fun `отчёт содержит состояние сессии без секретов`() {
        val report = DiagnosticsExporter().build(
            profiles = profiles,
            session = SessionSummary(
                profileId = "profile-1",
                state = "CONNECTED",
                bytesIn = 1024,
                bytesOut = 2048,
                tunnelAddress = "10.8.0.2",
                tunnelMtu = 1500,
            ),
        )

        assertTrue(report.activeSession != null)
        assertTrue(report.activeSession?.state == "CONNECTED")
        assertTrue(report.activeSession?.tunnelAddress == "10.8.0.2")
    }

    @Test
    fun `список профилей в отчёте содержит тип туннеля`() {
        val report = DiagnosticsExporter().build(profiles)

        assertTrue(report.profiles.first().tunnelType == "SPLIT")
        assertTrue(report.profiles.first().requiresAuth)
    }
}
