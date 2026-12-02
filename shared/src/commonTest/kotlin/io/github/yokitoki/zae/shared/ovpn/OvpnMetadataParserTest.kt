package io.github.yokitoki.zae.shared.ovpn

import io.github.yokitoki.zae.shared.domain.ImportRejectionReason
import io.github.yokitoki.zae.shared.domain.TransportProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки разбора метаданных конфигурации `.ovpn`.
 */
class OvpnMetadataParserTest {

    private fun parse(text: String): OvpnMetadata =
        (OvpnMetadataParser.parse(text, fallbackName = "Профиль") as OvpnParseResult.Success).metadata

    private fun failure(text: String): OvpnParseResult.Failure =
        OvpnMetadataParser.parse(text, fallbackName = "Профиль") as OvpnParseResult.Failure

    @Test
    fun `извлекаются адреса серверов и протокол`() {
        val metadata = parse(
            """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            remote backup.example.com 443
            """.trimIndent(),
        )

        assertEquals(2, metadata.remotes.size)
        assertEquals("vpn.example.com", metadata.remotes[0].host)
        assertEquals(1194, metadata.remotes[0].port)
        assertEquals(TransportProtocol.UDP, metadata.remotes[0].protocol)
        assertEquals("backup.example.com", metadata.remotes[1].host)
        assertEquals(443, metadata.remotes[1].port)
        assertEquals(TransportProtocol.UDP, metadata.protocol)
    }

    @Test
    fun `протокол tcp меняет стандартный порт`() {
        val metadata = parse(
            """
            client
            proto tcp
            remote vpn.example.com
            """.trimIndent(),
        )

        assertEquals(TransportProtocol.TCP, metadata.remotes[0].protocol)
        assertEquals(443, metadata.remotes[0].port)
    }

    @Test
    fun `определяется необходимость аутентификации`() {
        val metadata = parse(
            """
            client
            remote vpn.example.com 1194
            auth-user-pass
            """.trimIndent(),
        )

        assertTrue(metadata.requiresAuth)
        assertFalse(metadata.hasStaticChallenge)
    }

    @Test
    fun `определяется статический challenge`() {
        val metadata = parse(
            """
            client
            remote vpn.example.com 1194
            static-challenge "Введите код"
            """.trimIndent(),
        )

        assertTrue(metadata.hasStaticChallenge)
    }

    @Test
    fun `определяется перехват трафика и маршруты`() {
        val metadata = parse(
            """
            client
            remote vpn.example.com 1194
            redirect-gateway def1
            route 10.0.0.0 255.0.0.0
            route 192.168.0.0 255.255.0.0
            """.trimIndent(),
        )

        assertTrue(metadata.hasRedirectGateway)
        assertEquals(2, metadata.routeCount)
    }

    @Test
    fun `извлекаются шифры`() {
        val metadata = parse(
            """
            client
            remote vpn.example.com 1194
            cipher AES-256-GCM
            data-ciphers AES-256-GCM:AES-128-GCM
            """.trimIndent(),
        )

        assertEquals(listOf("AES-256-GCM", "AES-128-GCM"), metadata.ciphers)
    }

    @Test
    fun `имя профиля берётся из директивы name`() {
        val metadata = parse(
            """
            name Рабочий сервер
            client
            remote vpn.example.com 1194
            """.trimIndent(),
        )

        assertEquals("Рабочий сервер", metadata.name)
    }

    @Test
    fun `при отсутствии name используется запасное имя`() {
        val metadata = parse(
            """
            client
            remote vpn.example.com 1194
            """.trimIndent(),
        )

        assertEquals("Профиль", metadata.name)
    }

    @Test
    fun `комментарии и пустые строки пропускаются`() {
        val metadata = parse(
            """
            # комментарий
            ; другой комментарий

            client
            remote vpn.example.com 1194
            """.trimIndent(),
        )

        assertEquals(1, metadata.remotes.size)
    }

    @Test
    fun `тело встроенных блоков не разбирается`() {
        val metadata = parse(
            """
            client
            remote vpn.example.com 1194
            <ca>
            -----BEGIN CERTIFICATE-----
            MIIB...
            -----END CERTIFICATE-----
            </ca>
            <cert>
            -----BEGIN CERTIFICATE-----
            MIIB...
            -----END CERTIFICATE-----
            </cert>
            """.trimIndent(),
        )

        // Блок не содержит директив, поэтому счётчик остаётся равным числу
        // настоящих директив, а сертификаты не попадают в метаданные.
        assertEquals(2, metadata.directiveCount)
        assertFalse(metadata.ciphers.any { it.contains("BEGIN") })
    }

    @Test
    fun `файл без директивы remote отклоняется`() {
        val result = failure(
            """
            client
            dev tun
            """.trimIndent(),
        )

        assertEquals(ImportRejectionReason.UNKNOWN_FORMAT, result.reason)
    }

    @Test
    fun `пустой файл отклоняется`() {
        val result = failure("")

        assertEquals(ImportRejectionReason.UNKNOWN_FORMAT, result.reason)
    }
}
