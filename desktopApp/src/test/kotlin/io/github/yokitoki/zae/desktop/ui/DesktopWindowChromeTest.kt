package io.github.yokitoki.zae.desktop.ui

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки оформления окна macOS.
 *
 * Прозрачный заголовок — системная особенность macOS: её нельзя проверить
 * на другой платформе, поэтому здесь проверяется то, что от неё зависит:
 * определение полноэкранного режима, от которого зависит запас под
 * системные кнопки в заголовке.
 */
class DesktopWindowChromeTest {

    @Test
    fun `окно на весь экран считается полноэкранным`() {
        val screen = Rectangle(0, 0, 1920, 1080)

        assertTrue(isFullscreen(Rectangle(0, 0, 1920, 1080), screen))
        assertTrue(isFullscreen(Rectangle(100, 100, 2000, 1200), screen))
    }

    @Test
    fun `окно меньше экрана не считается полноэкранным`() {
        val screen = Rectangle(0, 0, 1920, 1080)

        assertFalse(isFullscreen(Rectangle(0, 0, 1919, 1080), screen))
        assertFalse(isFullscreen(Rectangle(0, 0, 1920, 1079), screen))
        assertFalse(isFullscreen(Rectangle(0, 0, 408, 672), screen))
    }
}
