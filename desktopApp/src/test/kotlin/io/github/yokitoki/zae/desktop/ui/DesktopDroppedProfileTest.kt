package io.github.yokitoki.zae.desktop.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Проверки разбора перетащенного файла конфигурации.
 *
 * В окно можно перетащить и посторонний объект: такой объект не должен
 * менять состояние профилей.
 */
class DesktopDroppedProfileTest {

    @Test
    fun `первый файл конфигурации выбирается`() {
        val first = File(temporaryDirectory(), "first.ovpn").apply { writeText("client\n") }
        val second = File(temporaryDirectory(), "second.ovpn").apply { writeText("client\n") }

        val result = DesktopDroppedProfile.firstFile(
            listOf(first.toURI().toString(), second.toURI().toString()),
        )

        assertEquals(first, result)
    }

    @Test
    fun `объект не являющийся файлом игнорируется`() {
        val file = File(temporaryDirectory(), "client.ovpn").apply { writeText("client\n") }

        val result = DesktopDroppedProfile.firstFile(
            listOf("not-a-uri", file.toURI().toString()),
        )

        assertEquals(file, result)
    }

    @Test
    fun `пустой список не даёт файла`() {
        assertNull(DesktopDroppedProfile.firstFile(emptyList()))
    }

    @Test
    fun `несуществующий файл не принимается`() {
        val missing = File(temporaryDirectory(), "missing.ovpn")

        assertNull(DesktopDroppedProfile.firstFile(listOf(missing.toURI().toString())))
    }

    private fun temporaryDirectory(): File =
        java.nio.file.Files.createTempDirectory("zae-dropped").toFile()
}
