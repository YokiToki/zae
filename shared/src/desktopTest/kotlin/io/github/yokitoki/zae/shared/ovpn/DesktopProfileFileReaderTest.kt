package io.github.yokitoki.zae.shared.ovpn

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Проверки чтения файла конфигурации с диска.
 *
 * Чтение — единственное место, где размер файла ограничивается до
 * попадания содержимого в память, поэтому отказные случаи проверяются
 * отдельно: пользователь должен получить причину, а не падение.
 */
class DesktopProfileFileReaderTest {

    @Test
    fun `файл конфигурации читается`() {
        val file = temporaryFile("client.ovpn")
        file.writeText("client\ndev tun\nremote vpn.example.org 1194\n")

        val result = OvpnFileReader.read(file)

        assertIs<OvpnFileReadResult.Success>(result)
        assertTrue(result.content.contains("remote vpn.example.org 1194"))
    }

    @Test
    fun `имя файла без расширения предлагается как имя профиля`() {
        val file = temporaryFile("work-server.ovpn")

        assertEquals("work-server", OvpnFileReader.suggestedName(file))
    }

    @Test
    fun `отсутствующий файл отклоняется`() {
        val file = File(temporaryDirectory(), "missing.ovpn")

        val result = OvpnFileReader.read(file)

        assertEquals(
            OvpnFileReadFailure.NOT_FOUND,
            assertIs<OvpnFileReadResult.Failure>(result).reason,
        )
    }

    @Test
    fun `каталог вместо файла отклоняется`() {
        val directory = File(temporaryDirectory(), "profiles.ovpn")
        directory.mkdirs()

        val result = OvpnFileReader.read(directory)

        assertEquals(
            OvpnFileReadFailure.NOT_A_FILE,
            assertIs<OvpnFileReadResult.Failure>(result).reason,
        )
    }

    @Test
    fun `файл с другим расширением отклоняется`() {
        val file = temporaryFile("client.conf")
        file.writeText("client\n")

        val result = OvpnFileReader.read(file)

        assertEquals(
            OvpnFileReadFailure.NOT_A_PROFILE_EXTENSION,
            assertIs<OvpnFileReadResult.Failure>(result).reason,
        )
    }

    @Test
    fun `файл больше предела отклоняется без чтения`() {
        val file = temporaryFile("huge.ovpn")
        file.writeBytes(ByteArray(OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES + 1))

        val result = OvpnFileReader.read(file)

        assertEquals(
            OvpnFileReadFailure.TOO_LARGE,
            assertIs<OvpnFileReadResult.Failure>(result).reason,
        )
    }

    @Test
    fun `файл ровно предельного размера читается`() {
        val file = temporaryFile("limit.ovpn")
        val content = "a".repeat(OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES)
        file.writeText(content)

        val result = OvpnFileReader.read(file)

        assertIs<OvpnFileReadResult.Success>(result)
        assertEquals(content.length, result.content.length)
    }

    private fun temporaryDirectory(): File =
        java.nio.file.Files.createTempDirectory("zae-ovpn-reader").toFile()

    private fun temporaryFile(name: String): File =
        File(temporaryDirectory(), name)
}
