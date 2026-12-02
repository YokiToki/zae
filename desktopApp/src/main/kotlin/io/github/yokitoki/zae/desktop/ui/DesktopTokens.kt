package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yokitoki.zae.shared.design.ZaeRadii
import io.github.yokitoki.zae.shared.design.ZaeSpacing
import io.github.yokitoki.zae.shared.design.ZaeTokens
import io.github.yokitoki.zae.shared.design.ZaeTypography
import io.github.yokitoki.zae.shared.design.desktopZaeTokens

/**
 * Компактные токены macOS.
 *
 * Общие токены `:shared` не меняются: плотность — свойство платформы,
 * поэтому значения переопределяются здесь, поверх [desktopZaeTokens].
 *
 * Отличия от обычной настольной раскладки:
 * - отступы уменьшены вдвое: интерфейс рассчитан на мышь и клавиатуру,
 *   а не на чтение с расстояния, как на телевизоре;
 * - круглая кнопка соединения и карточка профиля меньше: в окне
 *   одновременно видны профили и список туннелей;
 * - шрифты чуть меньше: в плотных списках крупный текст съедает высоту.
 *
 * @param dark тёмная тема.
 * @return токены плотной раскладки macOS.
 */
fun desktopCompactTokens(dark: Boolean = false): ZaeTokens {
    val base = desktopZaeTokens(dark)
    return base.copy(
        typography = ZaeTypography(
            displayLarge = 30.sp,
            displayMedium = 24.sp,
            titleLarge = 16.sp,
            titleMedium = 14.sp,
            bodyLarge = 14.sp,
            bodyMedium = 13.sp,
            labelLarge = 13.sp,
            labelSmall = 11.sp,
        ),
        spacing = ZaeSpacing(
            none = 0.dp,
            extraSmall = 2.dp,
            small = 4.dp,
            medium = 8.dp,
            large = 12.dp,
            extraLarge = 16.dp,
            huge = 24.dp,
        ),
        radii = ZaeRadii(
            small = 4.dp,
            medium = 8.dp,
            large = 12.dp,
            full = 999.dp,
        ),
        sizes = base.sizes.copy(
            touchTargetSize = 32.dp,
            connectButtonSize = 96.dp,
            profileCardWidth = 240.dp,
            statusRowHeight = 40.dp,
        ),
    )
}
