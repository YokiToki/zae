package io.github.yokitoki.zae.shared.ovpn

import io.github.yokitoki.zae.shared.domain.ImportRejectionReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки allowlist директив конфигурации.
 */
class DirectiveAllowlistTest {

    private fun rejectionOf(text: String): OvpnParseResult.Failure =
        OvpnMetadataParser.parse(text, fallbackName = "Профиль") as OvpnParseResult.Failure

    @Test
    fun `директива внешнего скрипта отклоняется`() {
        val result = rejectionOf(
            """
            client
            remote vpn.example.com 1194
            script-security 2
            """.trimIndent(),
        )

        assertEquals(ImportRejectionReason.UNSUPPORTED_DIRECTIVE, result.reason)
        assertTrue(result.detail.contains("script-security"))
    }

    @Test
    fun `запрещённые директивы отклоняются`() {
        listOf(
            "up /tmp/hook.sh",
            "down /tmp/hook.sh",
            "route-up /tmp/hook.sh",
            "plugin /tmp/plugin.so",
            "askpass /tmp/pass.sh",
            "tls-verify /tmp/script",
            "management 127.0.0.1 7505",
            "user nobody",
            "chroot /tmp",
        ).forEach { directive ->
            val result = rejectionOf(
                """
                client
                remote vpn.example.com 1194
                $directive
                """.trimIndent(),
            )

            assertEquals(
                ImportRejectionReason.UNSUPPORTED_DIRECTIVE,
                result.reason,
                "Директива «$directive» должна отклоняться",
            )
        }
    }

    @Test
    fun `ссылка на внешний файл сертификата отклоняется`() {
        listOf("ca ca.crt", "cert client.crt", "key client.key", "dh dh.pem").forEach { directive ->
            val result = rejectionOf(
                """
                client
                remote vpn.example.com 1194
                $directive
                """.trimIndent(),
            )

            assertEquals(
                ImportRejectionReason.UNSUPPORTED_DIRECTIVE,
                result.reason,
                "Директива «$directive» должна отклоняться",
            )
            assertTrue(result.detail.contains("внешний файл"))
        }
    }

    @Test
    fun `встроенные сертификаты разрешены`() {
        val result = OvpnMetadataParser.parse(
            """
            client
            remote vpn.example.com 1194
            <ca>
            -----BEGIN CERTIFICATE-----
            MIIB...
            -----END CERTIFICATE-----
            </ca>
            """.trimIndent(),
            fallbackName = "Профиль",
        )

        assertTrue(result is OvpnParseResult.Success)
    }

    @Test
    fun `неизвестная директива отклоняется`() {
        val result = rejectionOf(
            """
            client
            remote vpn.example.com 1194
            some-unknown-option value
            """.trimIndent(),
        )

        assertEquals(ImportRejectionReason.UNSUPPORTED_DIRECTIVE, result.reason)
        assertTrue(result.detail.contains("some-unknown-option"))
    }

    @Test
    fun `допустимые директивы принимаются`() {
        val result = OvpnMetadataParser.parse(
            """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            cipher AES-256-GCM
            auth-user-pass
            persist-key
            persist-tun
            reneg-sec 3600
            keepalive 10 60
            tun-mtu 1500
            redirect-gateway def1
            """.trimIndent(),
            fallbackName = "Профиль",
        )

        assertTrue(result is OvpnParseResult.Success)
    }

    @Test
    fun `токен аутентификации отклоняется`() {
        val result = rejectionOf(
            """
            client
            remote vpn.example.com 1194
            auth-token abcdef
            """.trimIndent(),
        )

        assertEquals(ImportRejectionReason.UNSUPPORTED_DIRECTIVE, result.reason)
    }

    @Test
    fun `проверка директивы возвращает причину отказа`() {
        assertNotNull(OvpnDirectiveAllowlist.rejectReason("up", listOf("/tmp/x.sh")))
        assertNotNull(OvpnDirectiveAllowlist.rejectReason("ca", listOf("ca.crt")))
        assertNotNull(OvpnDirectiveAllowlist.rejectReason("unknown-directive", emptyList()))
        assertNull(OvpnDirectiveAllowlist.rejectReason("remote", listOf("host", "1194")))
    }

    @Test
    fun `все директивы PKI запрещают ссылку на внешний файл`() {
        // Список обязан совпадать с запрещёнными файловыми директивами
        // привилегированного помощника: иначе конфигурация, принятая
        // приложением, отклонялась бы помощником на границе доверия.
        val fileReferenceDirectives = listOf(
            "ca",
            "cert",
            "key",
            "dh",
            "pkcs12",
            "extra-certs",
            "tls-auth",
            "tls-crypt",
            "tls-crypt-v2",
        )

        fileReferenceDirectives.forEach { directive ->
            assertNotNull(
                OvpnDirectiveAllowlist.rejectReason(directive, listOf("file.pem")),
                "Директива $directive должна отклонять ссылку на файл",
            )
        }
    }

    @Test
    fun `встроенный блок PKI не отклоняется`() {
        // Сертификаты, встроенные в конфигурацию, разрешены: запрещена
        // только ссылка на внешний файл.
        assertNull(OvpnDirectiveAllowlist.rejectReason("ca", emptyList()))
        assertNull(OvpnDirectiveAllowlist.rejectReason("tls-auth", emptyList()))
    }

    @Test
    fun `превышение размера файла отклоняется`() {
        val huge = buildString {
            append("client\n")
            append("remote vpn.example.com 1194\n")
            repeat(20_000) {
                append("# ")
                append("x".repeat(40))
                append("\n")
            }
        }

        val result = rejectionOf(huge)

        assertEquals(ImportRejectionReason.FILE_TOO_LARGE, result.reason)
    }

    @Test
    fun `превышение числа директив отклоняется`() {
        val many = buildString {
            append("client\n")
            append("remote vpn.example.com 1194\n")
            repeat(OvpnDirectiveAllowlist.MAX_DIRECTIVES + 10) { append("verb 3\n") }
        }

        val result = rejectionOf(many)

        assertEquals(ImportRejectionReason.TOO_MANY_DIRECTIVES, result.reason)
    }
}
