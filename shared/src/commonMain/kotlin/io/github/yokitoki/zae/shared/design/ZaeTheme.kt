package io.github.yokitoki.zae.shared.design

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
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
 * Оформление тёмное и не зависит от системных настроек: светлая версия
 * не описана в утверждённом прототипе, поэтому её не существует.
 *
 * Тема задаёт и токены ZAE, и цветовую схему Material 3: общие компоненты
 * используют токены напрямую, а платформенные — материал-компоненты,
 * оформленные под ту же палитру.
 *
 * @param tokens токены платформы.
 */
@Composable
fun ZaeTheme(
    tokens: ZaeTokens = desktopZaeTokens(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalZaeTokens provides tokens) {
        MaterialTheme(
            colorScheme = tokens.colors.toColorScheme(),
            typography = zaeTypography(),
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
private fun ZaeColors.toColorScheme(): ColorScheme = darkColorScheme(
    primary = primary,
    onPrimary = onPrimary,
    primaryContainer = accentSoft,
    onPrimaryContainer = primary,
    secondary = muted,
    onSecondary = onBackground,
    background = background,
    onBackground = onBackground,
    surface = surface,
    onSurface = onSurface,
    surfaceVariant = control,
    onSurfaceVariant = muted,
    outline = border,
    outlineVariant = controlBorder,
    error = danger,
    onError = onDanger,
)
