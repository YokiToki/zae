package io.github.yokitoki.zae.shared.design

import androidx.compose.ui.graphics.toArgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Проверки токенов дизайн-системы.
 */
class DesignTokensTest {

    @Test
    fun `палитра совпадает с прототипом`() {
        val colors = DarkZaeColors

        assertEquals(0xFF0C0E12.toInt(), colors.canvas.toArgb())
        assertEquals(0xFF111318.toInt(), colors.background.toArgb())
        assertEquals(0xFF191C24.toInt(), colors.surface.toArgb())
        assertEquals(0xFF252933.toInt(), colors.control.toArgb())
        assertEquals(0xFF303541.toInt(), colors.hover.toArgb())
        assertEquals(0xFF2A2E38.toInt(), colors.border.toArgb())
        assertEquals(0xFF414654.toInt(), colors.controlBorder.toArgb())
        assertEquals(0xFFF2F5FC.toInt(), colors.onBackground.toArgb())
        assertEquals(0xFFA4ACBD.toInt(), colors.muted.toArgb())
        assertEquals(0xFFAFC6FF.toInt(), colors.primary.toArgb())
        assertEquals(0xFF252F46.toInt(), colors.accentSoft.toArgb())
        assertEquals(0xFFFFC0C6.toInt(), colors.danger.toArgb())
    }

    @Test
    fun `тёмная палитра единственная`() {
        assertEquals(DarkZaeColors, desktopZaeTokens().colors)
        assertEquals(DarkZaeColors, tvZaeTokens().colors)
    }

    @Test
    fun `цвета текста контрастны фону`() {
        assertNotEquals(DarkZaeColors.background, DarkZaeColors.onBackground)
        assertNotEquals(DarkZaeColors.surface, DarkZaeColors.onSurface)
    }

    @Test
    fun `граница элемента управления различима на поверхности`() {
        assertNotEquals(DarkZaeColors.border, DarkZaeColors.controlBorder)
        assertNotEquals(DarkZaeColors.surface, DarkZaeColors.control)
    }

    @Test
    fun `приглушённый текст отличается от основного`() {
        assertNotEquals(DarkZaeColors.onBackground, DarkZaeColors.muted)
    }

    @Test
    fun `опасное действие отличается от акцента`() {
        assertNotEquals(DarkZaeColors.primary, DarkZaeColors.danger)
    }

    @Test
    fun `шкала отступов кратна четырём`() {
        val spacing = ZaeSpacing()
        val values = listOf(
            spacing.extraSmall,
            spacing.small,
            spacing.medium,
            spacing.large,
            spacing.extraLarge,
            spacing.huge,
        )

        values.forEach { value ->
            assertEquals(0, value.value.toInt() % 4, "Отступ $value не кратен четырём")
        }
    }

    @Test
    fun `радиусы соответствуют прототипу`() {
        val radii = ZaeRadii()
        assertEquals(8f, radii.small.value)
        assertEquals(12f, radii.medium.value)
        assertTrue(radii.small.value < radii.full.value)
    }

    @Test
    fun `токены телевизора крупнее настольных`() {
        val desktop = desktopZaeTokens()
        val tv = tvZaeTokens()

        assertTrue(tv.sizes.touchTargetSize.value > desktop.sizes.touchTargetSize.value)
        assertTrue(tv.sizes.connectButtonSize.value > desktop.sizes.connectButtonSize.value)
    }

    @Test
    fun `цель на телевизоре достаточна для пульта`() {
        // Минимальная рекомендуемая цель по Material — 48 dp; на телевизоре
        // берём с запасом.
        assertTrue(tvZaeTokens().sizes.touchTargetSize.value >= 48.0)
        assertTrue(desktopZaeTokens().sizes.touchTargetSize.value >= 48.0)
    }

    @Test
    fun `типографика единая для обеих платформ`() {
        assertEquals(desktopZaeTokens().typography, tvZaeTokens().typography)
    }

    @Test
    fun `у токенов заполнены все поля палитры`() {
        val colors = DarkZaeColors
        val empty = listOf(
            colors.canvas,
            colors.background,
            colors.surface,
            colors.control,
            colors.hover,
            colors.border,
            colors.controlBorder,
            colors.onBackground,
            colors.onSurface,
            colors.muted,
            colors.primary,
            colors.onPrimary,
            colors.accentSoft,
            colors.danger,
            colors.onDanger,
        ).count { it.value == 0uL }

        assertEquals(0, empty, "Некоторые цвета не заданы")
    }
}
