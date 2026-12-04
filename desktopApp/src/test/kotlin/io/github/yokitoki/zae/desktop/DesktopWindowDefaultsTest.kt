package io.github.yokitoki.zae.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки размеров окна macOS.
 *
 * Окно приложения — узкая вертикальная колонка из прототипа. Отклонение
 * от прототипных значений меняет всю раскладку: шапка со значками и
 * круглая кнопка подключения рассчитаны на эту ширину.
 */
class DesktopWindowDefaultsTest {

    @Test
    fun `размер окна соответствует прототипу`() {
        assertEquals(408, DesktopWindowDefaults.WidthDp)
        assertEquals(672, DesktopWindowDefaults.HeightDp)
    }

    @Test
    fun `окно выше, чем шире`() {
        // Вертикальная ориентация: окно должно быть заметно выше своей
        // ширины, иначе это горизонтальная панель, а не колонка.
        assertTrue(
            DesktopWindowDefaults.HeightDp > DesktopWindowDefaults.WidthDp,
            "Окно должно быть вертикальным",
        )
    }

    @Test
    fun `минимальный размер не превышает размер по умолчанию`() {
        assertTrue(DesktopWindowDefaults.MinWidthDp <= DesktopWindowDefaults.WidthDp)
        assertTrue(DesktopWindowDefaults.MinHeightDp <= DesktopWindowDefaults.HeightDp)
    }
}
