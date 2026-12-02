package io.github.yokitoki.zae.shared.design

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Проверки токенов дизайн-системы.
 */
class DesignTokensTest {

    @Test
    fun `светлая и тёмная темы различаются по фону`() {
        assertNotEquals(LightZaeColors.background, DarkZaeColors.background)
    }

    @Test
    fun `цвета текста контрастны фону`() {
        assertNotEquals(LightZaeColors.background, LightZaeColors.onBackground)
        assertNotEquals(DarkZaeColors.background, DarkZaeColors.onBackground)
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
    fun `радиусы упорядочены по возрастанию`() {
        val radii = ZaeRadii()
        assertTrue(radii.small.value < radii.medium.value)
        assertTrue(radii.medium.value < radii.large.value)
        assertTrue(radii.large.value < radii.full.value)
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
    fun `токены платформ используют одну палитру`() {
        assertEquals(LightZaeColors, desktopZaeTokens().colors)
        assertEquals(LightZaeColors, tvZaeTokens().colors)
        assertEquals(DarkZaeColors, desktopZaeTokens(dark = true).colors)
        assertEquals(DarkZaeColors, tvZaeTokens(dark = true).colors)
    }

    @Test
    fun `типографика единая для обеих платформ`() {
        assertEquals(desktopZaeTokens().typography, tvZaeTokens().typography)
    }

    @Test
    fun `у токенов заполнены все поля палитры`() {
        val colors = LightZaeColors
        val empty = listOf(
            colors.primary,
            colors.onPrimary,
            colors.background,
            colors.onBackground,
            colors.surface,
            colors.onSurface,
            colors.error,
        ).count { it.value == 0uL }

        assertEquals(0, empty, "Некоторые цвета не заданы")
    }
}
