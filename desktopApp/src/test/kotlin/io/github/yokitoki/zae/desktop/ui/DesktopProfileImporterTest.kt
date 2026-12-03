package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadFailure
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Проверки подготовки файла конфигурации к импорту.
 *
 * Настольный слой отвечает только за чтение файла и за причину отказа:
 * правила допустимости проверяет общий конвейер импорта.
 */
class DesktopProfileImporterTest {

    @Test
    fun `файл конфигурации готовится к импорту`() {
        val file = File(temporaryDirectory(), "work.ovpn")
        file.writeText("client\nremote vpn.example.org 1194\n")

        val result = DesktopProfileImporter.prepare(file)

        val ready = assertIs<DesktopImportResult.Ready>(result)
        assertEquals("work", ready.suggestedName)
        assertTrue(ready.content.contains("remote vpn.example.org 1194"))
    }

    @Test
    fun `несуществующий файл отклоняется с понятной причиной`() {
        val file = File(temporaryDirectory(), "missing.ovpn")

        val result = DesktopProfileImporter.prepare(file)

        assertEquals(
            OvpnFileReadFailure.NOT_FOUND,
            assertIs<DesktopImportResult.Rejected>(result).reason,
        )
    }

    @Test
    fun `файл с чужим расширением отклоняется`() {
        val file = File(temporaryDirectory(), "client.conf")
        file.writeText("client\n")

        val result = DesktopProfileImporter.prepare(file)

        assertEquals(
            OvpnFileReadFailure.NOT_A_PROFILE_EXTENSION,
            assertIs<DesktopImportResult.Rejected>(result).reason,
        )
    }

    @Test
    fun `каталог вместо файла отклоняется`() {
        val directory = File(temporaryDirectory(), "profiles.ovpn")
        directory.mkdirs()

        val result = DesktopProfileImporter.prepare(directory)

        assertEquals(
            OvpnFileReadFailure.NOT_A_FILE,
            assertIs<DesktopImportResult.Rejected>(result).reason,
        )
    }

    @Test
    fun `отказ от выбора файла не готовит импорт`() {
        val result = DesktopProfileImporter.prepare(null)

        assertEquals(null, result)
    }

    private fun temporaryDirectory(): File =
        java.nio.file.Files.createTempDirectory("zae-desktop-import").toFile()
}
