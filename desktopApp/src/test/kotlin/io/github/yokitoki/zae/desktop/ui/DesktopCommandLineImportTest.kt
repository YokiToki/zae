package io.github.yokitoki.zae.desktop.ui

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Проверки разбора аргументов командной строки.
 */
class DesktopCommandLineImportTest {

    @Test
    fun `путь после ключа импорта разбирается`() {
        val file = DesktopCommandLineImport.parse(arrayOf("--import", "/tmp/client.ovpn"))

        assertEquals("/tmp/client.ovpn", file?.path)
    }

    @Test
    fun `путь после знака равенства разбирается`() {
        val file = DesktopCommandLineImport.parse(arrayOf("--import=/tmp/client.ovpn"))

        assertEquals("/tmp/client.ovpn", file?.path)
    }

    @Test
    fun `путь с пробелами сохраняется целиком`() {
        val file = DesktopCommandLineImport.parse(arrayOf("--import", "/tmp/мой профиль.ovpn"))

        assertEquals("/tmp/мой профиль.ovpn", file?.path)
    }

    @Test
    fun `без аргументов импорта нет`() {
        assertNull(DesktopCommandLineImport.parse(emptyArray()))
    }

    @Test
    fun `чужие аргументы игнорируются`() {
        assertNull(DesktopCommandLineImport.parse(arrayOf("--help", "--version")))
    }

    @Test
    fun `ключ импорта без пути не считается файлом`() {
        assertNull(DesktopCommandLineImport.parse(arrayOf("--import")))
    }

    @Test
    fun `пустой путь после знака равенства не считается файлом`() {
        assertNull(DesktopCommandLineImport.parse(arrayOf("--import=")))
    }
}
