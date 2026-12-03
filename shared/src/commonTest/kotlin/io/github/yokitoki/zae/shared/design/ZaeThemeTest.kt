package io.github.yokitoki.zae.shared.design

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Проверки темы оформления.
 *
 * Тема одна — тёмная: переключателя светлого варианта нет, поэтому
 * интерфейс выглядит одинаково при любых системных настройках.
 */
class ZaeThemeTest {

    @Test
    fun `тема не меняет палитру`() {
        val tokens = desktopZaeTokens()

        assertEquals(DarkZaeColors, tokens.colors)
    }

    @Test
    fun `токены темы доступны без параметров`() {
        assertNotNull(desktopZaeTokens())
        assertNotNull(tvZaeTokens())
    }

    @Test
    fun `тема телевизора отличается только размерами`() {
        val desktop = desktopZaeTokens()
        val tv = tvZaeTokens()

        assertEquals(desktop.colors, tv.colors)
        assertEquals(desktop.typography, tv.typography)
        assertEquals(desktop.spacing, tv.spacing)
        assertEquals(desktop.radii, tv.radii)
    }
}
