package io.github.yokitoki.zae.shared.design

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Токены темы, доступные из любого места компоновки.
 *
 * Значение по умолчанию — настольные токены: они подходят для отрисовки
 * в тестах и в предпросмотрах, где платформа неизвестна.
 */
val LocalZaeTokens = staticCompositionLocalOf { desktopZaeTokens() }

/**
 * Тема оформления ZAE.
 *
 * Тема задаёт и токены ZAE, и цветовую схему Material 3: общие компоненты
 * используют токены напрямую, а платформенные — материал-компоненты,
 * оформленные под ту же палитру.
 *
 * @param dark тёмная тема; по умолчанию берётся из системных настроек.
 * @param tokens токены платформы.
 */
@Composable
fun ZaeTheme(
    dark: Boolean = isSystemInDarkTheme(),
    tokens: ZaeTokens = if (dark) desktopZaeTokens(dark = true) else desktopZaeTokens(),
    content: @Composable () -> Unit,
) {
    // Палитра токенов должна соответствовать выбранной теме: если тема
    // сменилась, а токены остались от прежней, цвета берутся из темы.
    val effectiveTokens = tokens.copy(
        colors = if (dark) DarkZaeColors else LightZaeColors,
    )

    CompositionLocalProvider(LocalZaeTokens provides effectiveTokens) {
        MaterialTheme(
            colorScheme = effectiveTokens.colors.toColorScheme(dark),
            content = content,
        )
    }
}

/**
 * Токены темы, доступные в composable-функциях.
 */
@Composable
fun zaeTokens(): ZaeTokens = LocalZaeTokens.current

/**
 * Преобразует цвета ZAE в цветовую схему Material 3.
 */
private fun ZaeColors.toColorScheme(dark: Boolean): ColorScheme = if (dark) {
    darkColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline,
        error = error,
        onError = onError,
    )
} else {
    lightColorScheme(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondary,
        onSecondary = onSecondary,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline,
        error = error,
        onError = onError,
    )
}
