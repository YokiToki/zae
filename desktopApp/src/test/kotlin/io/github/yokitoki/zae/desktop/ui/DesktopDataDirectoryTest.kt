package io.github.yokitoki.zae.desktop.ui

import org.junit.Test
import kotlin.test.assertEquals

/**
 * Проверки определения каталога данных.
 */
class DesktopDataDirectoryTest {

    @Test
    fun `по умолчанию используется каталог в домашнем каталоге`() {
        val root = DesktopDataDirectory.resolve(env = emptyMap(), userHome = "/home/user")

        assertEquals("/home/user/.zae", root.path)
    }

    @Test
    fun `переопределение окружения меняет каталог`() {
        val root = DesktopDataDirectory.resolve(
            env = mapOf(DesktopDataDirectory.OVERRIDE_ENV to "/tmp/zae-data"),
            userHome = "/home/user",
        )

        assertEquals("/tmp/zae-data", root.path)
    }

    @Test
    fun `пустое переопределение игнорируется`() {
        val root = DesktopDataDirectory.resolve(
            env = mapOf(DesktopDataDirectory.OVERRIDE_ENV to "   "),
            userHome = "/home/user",
        )

        assertEquals("/home/user/.zae", root.path)
    }
}
