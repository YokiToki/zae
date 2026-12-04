package io.github.yokitoki.zae.desktop

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки хранения геометрии окна.
 *
 * Окно приложения — узкая вертикальная колонка. Сохранённая ширина
 * ограничивается прототипной: широкое окно, оставшееся от прежних
 * версий, разъезжает шапку со значками.
 *
 * Размер хранится в логических единицах, а позиция — в пикселях экрана:
 * позиция физическая, иначе на Retina окно открывалось бы не там, где
 * его закрыли.
 */
class WindowStateStoreTest {

    @Test
    fun `сохранённая ширина ограничивается прототипной`() {
        val store = storeInTempDir()
        store.save(
            WindowGeometry(
                widthDp = 1200,
                heightDp = 800,
                xPx = null,
                yPx = null,
            ),
        )

        val geometry = assertNotNull(store.load())

        assertEquals(408, geometry.widthDp)
        assertEquals(800, geometry.heightDp)
    }

    @Test
    fun `узкая ширина сохраняется как есть`() {
        val store = storeInTempDir()
        store.save(
            WindowGeometry(
                widthDp = 320,
                heightDp = 640,
                xPx = null,
                yPx = null,
            ),
        )

        val geometry = assertNotNull(store.load())

        assertEquals(320, geometry.widthDp)
    }

    @Test
    fun `позиция окна сохраняется без изменений`() {
        val store = storeInTempDir()
        store.save(
            WindowGeometry(
                widthDp = 408,
                heightDp = 672,
                xPx = 120,
                yPx = 340,
            ),
        )

        val geometry = assertNotNull(store.load())

        assertEquals(120, geometry.xPx)
        assertEquals(340, geometry.yPx)
    }

    @Test
    fun `высота окна не ограничивается`() {
        val store = storeInTempDir()
        store.save(
            WindowGeometry(
                widthDp = 408,
                heightDp = 1400,
                xPx = null,
                yPx = null,
            ),
        )

        val geometry = assertNotNull(store.load())

        assertEquals(1400, geometry.heightDp)
    }

    @Test
    fun `отсутствующий файл не ломает загрузку`() {
        val store = WindowStateStore(File(Files.createTempDirectory("zae").toFile(), "window.properties"))

        assertNull(store.load())
    }

    @Test
    fun `повреждённый файл не ломает загрузку`() {
        val directory = Files.createTempDirectory("zae").toFile()
        val file = File(directory, "window.properties")
        file.writeText("window.widthDp=abc")

        assertNull(WindowStateStore(file).load())
    }

    @Test
    fun `неположительный размер отбрасывается`() {
        val directory = Files.createTempDirectory("zae").toFile()
        val file = File(directory, "window.properties")
        file.writeText("window.widthDp=0\nwindow.heightDp=100")

        assertNull(WindowStateStore(file).load())
    }

    /**
     * Создаёт хранилище в отдельном временном каталоге.
     */
    private fun storeInTempDir(): WindowStateStore {
        val directory = Files.createTempDirectory("zae").toFile()
        assertTrue(directory.isDirectory)

        return WindowStateStore(File(directory, "window.properties"))
    }
}
