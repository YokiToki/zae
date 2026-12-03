package io.github.yokitoki.zae.shared.design

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.font.FontFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/**
 * Проверки типографики.
 *
 * Заголовки набираются Manrope, основной текст — системным шрифтом:
 * так межстрочный интервал основного текста не зависит от начертания
 * и совпадает с системным.
 */
@OptIn(ExperimentalTestApi::class)
class ZaeTypographyTest {

    @Test
    fun `заголовки используют подключённый шрифт`() = runComposeUiTest {
        var headings = listOf<androidx.compose.ui.text.TextStyle>()

        setContent {
            val typography = zaeTypography()
            headings = listOf(
                typography.displayLarge,
                typography.displayMedium,
                typography.headlineLarge,
                typography.headlineMedium,
                typography.titleLarge,
                typography.titleMedium,
                typography.titleSmall,
            )
        }

        headings.forEach { style ->
            assertNotEquals(
                FontFamily.Default,
                style.fontFamily,
                "Заголовочный стиль должен набираться Manrope",
            )
        }
    }

    @Test
    fun `основной текст остаётся системным`() = runComposeUiTest {
        var body = listOf<androidx.compose.ui.text.TextStyle>()

        setContent {
            val typography = zaeTypography()
            body = listOf(
                typography.bodyLarge,
                typography.bodyMedium,
                typography.bodySmall,
                typography.labelLarge,
                typography.labelMedium,
                typography.labelSmall,
            )
        }

        body.forEach { style ->
            assertEquals(FontFamily.Default, style.fontFamily)
        }
    }

    @Test
    fun `типографика одинакова для обеих платформ`() {
        assertEquals(desktopZaeTokens().typography, tvZaeTokens().typography)
    }
}
