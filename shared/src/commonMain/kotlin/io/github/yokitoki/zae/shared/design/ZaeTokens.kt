package io.github.yokitoki.zae.shared.design

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Токены дизайн-системы ZAE.
 *
 * Токены — единственный источник значений для цвета, типографики, отступов
 * и радиусов. Оба приложения (Android TV и macOS) используют одни и те же
 * токены, поэтому интерфейс выглядит одинаково на обеих платформах.
 *
 * Значения не зависят от платформы, кроме размеров интерактивных
 * элементов: на TV элемент должен быть крупным, на macOS — компактным.
 * Разница вынесена в [ZaeTokens.touchTargetSize] и задаётся платформой.
 */
@Immutable
data class ZaeTokens(
    val colors: ZaeColors,
    val typography: ZaeTypography,
    val spacing: ZaeSpacing,
    val radii: ZaeRadii,
    val sizes: ZaeSizes,
)

/**
 * Цвета темы.
 */
@Immutable
data class ZaeColors(
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val error: Color,
    val onError: Color,
    val success: Color,
    val warning: Color,
    val disconnected: Color,
)

/**
 * Типографика.
 */
@Immutable
data class ZaeTypography(
    val displayLarge: TextUnit,
    val displayMedium: TextUnit,
    val titleLarge: TextUnit,
    val titleMedium: TextUnit,
    val bodyLarge: TextUnit,
    val bodyMedium: TextUnit,
    val labelLarge: TextUnit,
    val labelSmall: TextUnit,
)

/**
 * Шкала отступов.
 *
 * Значения кратны четырём: так их легко держать в согласии между
 * платформами.
 */
@Immutable
data class ZaeSpacing(
    val none: Dp = 0.dp,
    val extraSmall: Dp = 4.dp,
    val small: Dp = 8.dp,
    val medium: Dp = 12.dp,
    val large: Dp = 16.dp,
    val extraLarge: Dp = 24.dp,
    val huge: Dp = 32.dp,
)

/**
 * Радиусы скругления.
 */
@Immutable
data class ZaeRadii(
    val small: Dp = 8.dp,
    val medium: Dp = 16.dp,
    val large: Dp = 24.dp,
    val full: Dp = 999.dp,
)

/**
 * Размеры элементов.
 *
 * @property touchTargetSize минимальный размер интерактивного элемента:
 *   на TV это крупная цель, на macOS — привычная.
 * @property connectButtonSize диаметр круглой кнопки соединения.
 */
@Immutable
data class ZaeSizes(
    val touchTargetSize: Dp,
    val connectButtonSize: Dp,
    val profileCardWidth: Dp,
    val statusRowHeight: Dp,
)

/**
 * Светлая тема.
 */
val LightZaeColors = ZaeColors(
    primary = Color(0xFF2E6BE6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCE5FF),
    onPrimaryContainer = Color(0xFF00174B),
    secondary = Color(0xFF4A5C92),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF7F8FC),
    onBackground = Color(0xFF16181F),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF16181F),
    surfaceVariant = Color(0xFFE4E6EF),
    onSurfaceVariant = Color(0xFF464955),
    outline = Color(0xFFC3C6D2),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    success = Color(0xFF1E7A45),
    warning = Color(0xFF9A6300),
    disconnected = Color(0xFF6B7280),
)

/**
 * Тёмная тема.
 */
val DarkZaeColors = ZaeColors(
    primary = Color(0xFFAFC6FF),
    onPrimary = Color(0xFF002C71),
    primaryContainer = Color(0xFF164391),
    onPrimaryContainer = Color(0xFFDCE5FF),
    secondary = Color(0xFFB3C5F8),
    onSecondary = Color(0xFF1D2E5D),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE4E2E9),
    surface = Color(0xFF1A1C22),
    onSurface = Color(0xFFE4E2E9),
    surfaceVariant = Color(0xFF454751),
    onSurfaceVariant = Color(0xFFC6C5D0),
    outline = Color(0xFF8F9099),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    success = Color(0xFF7DDA9B),
    warning = Color(0xFFFFC46B),
    disconnected = Color(0xFF9AA0AC),
)

/**
 * Типографика по умолчанию.
 */
val DefaultZaeTypography = ZaeTypography(
    displayLarge = 57.sp,
    displayMedium = 45.sp,
    titleLarge = 22.sp,
    titleMedium = 16.sp,
    bodyLarge = 16.sp,
    bodyMedium = 14.sp,
    labelLarge = 14.sp,
    labelSmall = 12.sp,
)

/**
 * Токены для настольной платформы.
 */
fun desktopZaeTokens(dark: Boolean = false): ZaeTokens = ZaeTokens(
    colors = if (dark) DarkZaeColors else LightZaeColors,
    typography = DefaultZaeTypography,
    spacing = ZaeSpacing(),
    radii = ZaeRadii(),
    sizes = ZaeSizes(
        touchTargetSize = 48.dp,
        connectButtonSize = 168.dp,
        profileCardWidth = 320.dp,
        statusRowHeight = 56.dp,
    ),
)

/**
 * Токены для Android TV.
 *
 * Элементы крупнее: на телевизоре нет курсора мыши, попадать пальцем или
 * пультом нужно в крупную цель.
 */
fun tvZaeTokens(dark: Boolean = false): ZaeTokens = ZaeTokens(
    colors = if (dark) DarkZaeColors else LightZaeColors,
    typography = DefaultZaeTypography,
    spacing = ZaeSpacing(),
    radii = ZaeRadii(),
    sizes = ZaeSizes(
        touchTargetSize = 64.dp,
        connectButtonSize = 240.dp,
        profileCardWidth = 420.dp,
        statusRowHeight = 72.dp,
    ),
)
