package io.github.yokitoki.zae.shared.design

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.manrope_400
import io.github.yokitoki.zae.shared.resources.manrope_600
import io.github.yokitoki.zae.shared.resources.manrope_700
import io.github.yokitoki.zae.shared.resources.manrope_800
import org.jetbrains.compose.resources.Font

/**
 * Шрифт заголовков и названий профилей.
 *
 * Manrope распространяется по свободной лицензии OFL; условия указаны в
 * `NOTICE`. Подключаются только используемые начертания: 400, 600, 700 и
 * 800, чтобы не раздувать пакет.
 */
@Composable
fun zaeDisplayFontFamily(): FontFamily = FontFamily(
    Font(Res.font.manrope_400, FontWeight.Normal),
    Font(Res.font.manrope_600, FontWeight.SemiBold),
    Font(Res.font.manrope_700, FontWeight.Bold),
    Font(Res.font.manrope_800, FontWeight.ExtraBold),
)

/**
 * Шрифт основного текста.
 *
 * Прототип оставляет основной текст системным: так межстрочный интервал
 * и метрики не зависят от начертания, а текст читается привычно.
 */
val ZaeBodyFontFamily: FontFamily
    get() = FontFamily.Default

/**
 * Типографика Material 3, согласованная с токенами ZAE.
 *
 * Заголовки набираются Manrope, основной текст — системным шрифтом.
 */
@Composable
fun zaeTypography(): Typography {
    val display = zaeDisplayFontFamily()
    val body = ZaeBodyFontFamily
    return remember(display, body) {
        Typography(
            displayLarge = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 57.sp,
                lineHeight = 64.sp,
            ),
            displayMedium = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 45.sp,
                lineHeight = 52.sp,
            ),
            headlineLarge = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 32.sp,
                lineHeight = 38.sp,
            ),
            headlineMedium = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.Bold,
                fontSize = 28.sp,
                lineHeight = 34.sp,
            ),
            titleLarge = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                lineHeight = 28.sp,
            ),
            titleMedium = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp,
                lineHeight = 22.sp,
            ),
            titleSmall = TextStyle(
                fontFamily = display,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
            bodyLarge = TextStyle(
                fontFamily = body,
                fontWeight = FontWeight.Normal,
                fontSize = 16.sp,
                lineHeight = 24.sp,
            ),
            bodyMedium = TextStyle(
                fontFamily = body,
                fontWeight = FontWeight.Normal,
                fontSize = 14.sp,
                lineHeight = 21.sp,
            ),
            bodySmall = TextStyle(
                fontFamily = body,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
            labelLarge = TextStyle(
                fontFamily = body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            ),
            labelMedium = TextStyle(
                fontFamily = body,
                fontWeight = FontWeight.SemiBold,
                fontSize = 12.sp,
                lineHeight = 16.sp,
            ),
            labelSmall = TextStyle(
                fontFamily = body,
                fontWeight = FontWeight.Normal,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            ),
        )
    }
}
