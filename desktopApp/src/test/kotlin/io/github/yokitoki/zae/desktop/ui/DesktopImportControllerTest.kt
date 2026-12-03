package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadFailure
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки импорта профиля с диска.
 *
 * Настольный слой читает файл и объясняет причину отказа, а допустимость
 * конфигурации решает общий конвейер. Проверки убеждаются, что отказ
 * виден пользователю, а следующая удачная попытка снимает старое
 * сообщение: иначе на экране остаётся причина уже исправленной ошибки.
 */
class DesktopImportControllerTest {

    private val root: File = Files.createTempDirectory("zae-import-controller").toFile()

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private val config = """
        client
        dev tun
        remote vpn.example.com 1194
    """.trimIndent()

    @Test
    fun `прочитанный файл передаётся в конвейер`() = runTest {
        val file = File(root, "work-server.ovpn")
        file.writeText(config)
        val controller = DesktopImportController(scope = this)
        var suggestedName: String? = null
        var content: String? = null

        controller.import(file) { name, body ->
            suggestedName = name
            content = body
        }
        advanceUntilIdle()

        assertEquals("work-server", suggestedName)
        assertEquals(config, content)
        assertNull(controller.error.value)
    }

    @Test
    fun `отказ по причине файла виден пользователю`() = runTest {
        val controller = DesktopImportController(scope = this)
        var called = false

        controller.import(File(root, "missing.ovpn")) { _, _ -> called = true }
        advanceUntilIdle()

        assertEquals(OvpnFileReadFailure.NOT_FOUND, controller.error.value)
        assertTrue(!called)
    }

    @Test
    fun `файл с чужим расширением отклоняется`() = runTest {
        val file = File(root, "profile.txt")
        file.writeText(config)
        val controller = DesktopImportController(scope = this)

        controller.import(file) { _, _ -> }
        advanceUntilIdle()

        assertEquals(OvpnFileReadFailure.NOT_A_PROFILE_EXTENSION, controller.error.value)
    }

    @Test
    fun `успешная попытка снимает прежнюю причину отказа`() = runTest {
        val controller = DesktopImportController(scope = this)
        controller.import(File(root, "missing.ovpn")) { _, _ -> }
        advanceUntilIdle()
        assertNotNull(controller.error.value)

        val file = File(root, "work-server.ovpn")
        file.writeText(config)
        controller.import(file) { _, _ -> }
        advanceUntilIdle()

        assertNull(controller.error.value)
    }

    @Test
    fun `отмена выбора файла не меняет состояние`() = runTest {
        val controller = DesktopImportController(scope = this)
        var called = false

        controller.import(null) { _, _ -> called = true }
        advanceUntilIdle()

        assertNull(controller.error.value)
        assertTrue(!called)
    }

    @Test
    fun `сообщение об отказе можно сбросить`() = runTest {
        val controller = DesktopImportController(scope = this)
        controller.import(File(root, "missing.ovpn")) { _, _ -> }
        advanceUntilIdle()
        assertNotNull(controller.error.value)

        controller.clearError()

        assertNull(controller.error.value)
    }
}
