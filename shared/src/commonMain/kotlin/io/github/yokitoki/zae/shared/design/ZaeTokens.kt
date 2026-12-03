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
 * Цвета описаны по роли в интерфейсе, а не по терминологии Material:
 * фон окна, фон поверхности, фон элемента управления, фон при наведении,
 * граница поверхности, граница элемента управления, основной текст,
 * приглушённый текст, акцент, мягкий акцент, опасное действие. Так каждая
 * роль выражается одним токеном, и её нельзя спутать с другой.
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
 * Цвета оформления.
 *
 * Тёмная палитра — единственная: она задана утверждённым прототипом,
 * светлой версии у него нет.
 */
@Immutable
data class ZaeColors(
    /** Подложка за окном приложения. */
    val canvas: Color,
    /** Фон окна и экранов. */
    val background: Color,
    /** Фон поверхностей: списков, панелей, диалогов. */
    val surface: Color,
    /** Фон элементов управления: кнопок, переключателей, полей. */
    val control: Color,
    /** Фон элемента управления под указателем. */
    val hover: Color,
    /** Граница поверхности. */
    val border: Color,
    /** Граница элемента управления — различима на фоне поверхности. */
    val controlBorder: Color,
    /** Основной текст. */
    val onBackground: Color,
    /** Текст на поверхности. */
    val onSurface: Color,
    /** Приглушённый текст: подписи состояния, пояснения, версия. */
    val muted: Color,
    /** Акцент: основные действия и активное состояние. */
    val primary: Color,
    /** Текст и значки на акценте. */
    val onPrimary: Color,
    /** Мягкий акцент: фон выбранного и активного элемента. */
    val accentSoft: Color,
    /** Опасное действие: удаление, разрыв соединения. */
    val danger: Color,
    /** Текст на опасном действии. */
    val onDanger: Color,
    /** Подтверждённое состояние. */
    val success: Color,
    /** Предупреждение. */
    val warning: Color,
    /** Отключённое состояние. */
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
 *
 * Два значения по прототипу: 8 dp для элементов управления и 12 dp для
 * поверхностей.
 */
@Immutable
data class ZaeRadii(
    val small: Dp = 8.dp,
    val medium: Dp = 12.dp,
    val large: Dp = 12.dp,
    val full: Dp = 999.dp,
)

/**
 * Размеры элементов.
 *
 * @property touchTargetSize минимальный размер интерактивного элемента:
 *   на TV это крупная цель, на macOS — привычная.
 * @property connectButtonSize диаметр круглой кнопки соединения.
 * @property profileCardWidth ширина карточки профиля.
 * @property statusRowHeight высота строки состояния.
 */
@Immutable
data class ZaeSizes(
    val touchTargetSize: Dp,
    val connectButtonSize: Dp,
    val profileCardWidth: Dp,
    val statusRowHeight: Dp,
)

/**
 * Тёмная палитра — единственная схема оформления ZAE.
 */
val DarkZaeColors = ZaeColors(
    canvas = Color(0xFF0C0E12),
    background = Color(0xFF111318),
    surface = Color(0xFF191C24),
    control = Color(0xFF252933),
    hover = Color(0xFF303541),
    border = Color(0xFF2A2E38),
    controlBorder = Color(0xFF414654),
    onBackground = Color(0xFFF2F5FC),
    onSurface = Color(0xFFF2F5FC),
    muted = Color(0xFFA4ACBD),
    primary = Color(0xFFAFC6FF),
    onPrimary = Color(0xFF111318),
    accentSoft = Color(0xFF252F46),
    danger = Color(0xFFFFC0C6),
    onDanger = Color(0xFF111318),
    success = Color(0xFF7DDA9B),
    warning = Color(0xFFFFC46B),
    disconnected = Color(0xFFA4ACBD),
)

/**
 * Типографика по умолчанию.
 *
 * Заголовки и названия профилей набираются Manrope, основной текст —
 * системным шрифтом платформы.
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
fun desktopZaeTokens(): ZaeTokens = ZaeTokens(
    colors = DarkZaeColors,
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
fun tvZaeTokens(): ZaeTokens = ZaeTokens(
    colors = DarkZaeColors,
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
