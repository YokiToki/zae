package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.ui.window.WindowScope
import io.github.yokitoki.zae.shared.design.components.ZaeBanner
import io.github.yokitoki.zae.shared.design.components.ZaeIcons
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.icon_description_import
import io.github.yokitoki.zae.shared.resources.icon_description_pairing
import io.github.yokitoki.zae.shared.resources.icon_description_settings
import io.github.yokitoki.zae.shared.resources.icon_description_tunnels
import org.jetbrains.compose.resources.stringResource

/**
 * Заголовок окна macOS.
 *
 * Окно использует прозрачный системный заголовок: содержимое окна
 * продолжается под ним, а системные кнопки управления окном остаются на
 * месте. Поэтому в заголовке нужен запас слева — иначе содержимое уедет
 * под кнопки.
 *
 * Область заголовка целиком перетаскивает окно, поэтому кнопки внутри
 * неё должны сами отменять перетаскивание — иначе нажатие на кнопку
 * двигало бы окно.
 *
 * Действия показаны значками: подписи занимают больше места, чем знак,
 * и в узком окне не помещаются. Подсказка с названием действия появляется
 * при наведении.
 *
 * @param onOpenSettings действие кнопки настроек.
 * @param onOpenPairing действие кнопки сопряжения.
 * @param onOpenImport действие кнопки импорта профиля.
 * @param onOpenTunnels действие кнопки списка туннелей.
 * @param modifier модификатор макета.
 */
@Composable
fun WindowScope.DesktopTitleBar(
    onOpenSettings: () -> Unit,
    onOpenPairing: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenTunnels: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fullscreen by rememberFullscreenState()

    // В полноэкранном режиме системные кнопки уезжают в верхнюю панель
    // macOS, и запас под них больше не нужен.
    val leadingGap = if (fullscreen) 0.dp else TRAFFIC_LIGHTS_GAP

    DesktopTitleBarContent(
        onOpenSettings = onOpenSettings,
        onOpenPairing = onOpenPairing,
        onOpenImport = onOpenImport,
        onOpenTunnels = onOpenTunnels,
        leadingGap = leadingGap,
        modifier = modifier,
        dragHandle = { handleModifier ->
            WindowDraggableArea(modifier = handleModifier.height(TITLE_BAR_HEIGHT))
        },
    )
}

/**
 * Содержимое заголовка окна.
 *
 * Вынесено отдельно от окна: перетаскивание окна доступно только внутри
 * `Window`, а проверять само содержимое заголовка нужно и без окна.
 *
 * Баннер занимает высоту заголовка целиком: раньше он был выше строки и
 * выпирал за неё, из-за чего шапка выглядела кривой.
 *
 * @param onOpenSettings действие кнопки настроек.
 * @param onOpenPairing действие кнопки сопряжения.
 * @param onOpenImport действие кнопки импорта профиля.
 * @param onOpenTunnels действие кнопки списка туннелей.
 * @param leadingGap запас слева под системные кнопки окна.
 * @param modifier модификатор макета.
 * @param dragHandle область, перетаскивающая окно.
 */
@Composable
fun DesktopTitleBarContent(
    onOpenSettings: () -> Unit,
    onOpenPairing: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenTunnels: () -> Unit,
    leadingGap: Dp,
    modifier: Modifier = Modifier,
    dragHandle: @Composable (Modifier) -> Unit,
) {
    val tokens = zaeTokens()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(TITLE_BAR_HEIGHT)
            .testTag(TITLE_BAR_TAG)
            .background(tokens.colors.background)
            .padding(horizontal = tokens.spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
    ) {
        Spacer(modifier = Modifier.width(leadingGap))

        // Пустая область заголовка перетаскивает окно.
        dragHandle(Modifier.weight(1f))

        ZaeBanner(
            modifier = Modifier
                .height(TITLE_BAR_HEIGHT)
                // Ширина задана пропорцией баннера: без неё холст
                // сжимается в ноль, и логотип пропадает совсем.
                .aspectRatio(BANNER_ASPECT_RATIO)
                .testTag(TITLE_BAR_BANNER_TAG),
            background = tokens.colors.background,
            accent = tokens.colors.primary,
        )

        dragHandle(Modifier.weight(1f))

        DesktopIconButton(
            icon = ZaeIcons.IMPORT,
            label = stringResource(Res.string.icon_description_import),
            onClick = onOpenImport,
            tint = tokens.colors.muted,
        )

        DesktopIconButton(
            icon = ZaeIcons.TUNNELS,
            label = stringResource(Res.string.icon_description_tunnels),
            onClick = onOpenTunnels,
            tint = tokens.colors.muted,
        )

        DesktopIconButton(
            icon = ZaeIcons.PAIRING,
            label = stringResource(Res.string.icon_description_pairing),
            onClick = onOpenPairing,
            tint = tokens.colors.muted,
        )

        DesktopIconButton(
            icon = ZaeIcons.SETTINGS,
            label = stringResource(Res.string.icon_description_settings),
            onClick = onOpenSettings,
            tint = tokens.colors.muted,
        )
    }
}

/**
 * Признак полноэкранного режима окна.
 *
 * macOS переносит системные кнопки окна в верхнюю панель в полноэкранном
 * режиме, поэтому запас под них нужно убрать: иначе заголовок будет
 * пустым слева.
 */
@Composable
internal fun WindowScope.rememberFullscreenState(): androidx.compose.runtime.State<Boolean> {
    val state = remember { mutableStateOf(false) }

    LaunchedEffect(window) {
        while (true) {
            state.value = isWindowFullscreen(window)
            kotlinx.coroutines.delay(FULLSCREEN_POLL_INTERVAL_MS)
        }
    }

    return state
}

/**
 * Определяет, развёрнуто ли окно на весь экран.
 *
 * Оконный менеджер macOS сообщает о полноэкранном режиме через
 * графическую конфигурацию: границы конфигурации совпадают с границами
 * экрана. Отдельного флага у окна нет.
 *
 * @param window окно приложения.
 * @return true, если окно занимает весь экран.
 */
internal fun isWindowFullscreen(window: java.awt.Window): Boolean {
    val configuration = window.graphicsConfiguration ?: return false
    return isFullscreen(configuration.bounds, configuration.device.defaultConfiguration.bounds)
}

/**
 * Определяет, занимает ли окно весь экран.
 *
 * @param windowBounds границы окна.
 * @param screenBounds границы экрана.
 * @return true, если окно занимает весь экран.
 */
internal fun isFullscreen(
    windowBounds: java.awt.Rectangle,
    screenBounds: java.awt.Rectangle,
): Boolean = windowBounds.width >= screenBounds.width && windowBounds.height >= screenBounds.height

/**
 * Пропорция баннера: ширина к высоте.
 *
 * Баннер нарисован в пропорции 320×180, поэтому в шапке он занимает
 * такую же пропорцию и не искажается.
 */
private const val BANNER_ASPECT_RATIO = 320f / 180f

/**
 * Метка баннера в шапке.
 *
 * Метка нужна проверке: баннер обязан занимать высоту заголовка целиком,
 * иначе шапка выглядит кривой.
 */
internal const val TITLE_BAR_BANNER_TAG = "zae-title-bar-banner"

/**
 * Метка строки заголовка.
 */
internal const val TITLE_BAR_TAG = "zae-title-bar"

/**
 * Высота области заголовка.
 */
private val TITLE_BAR_HEIGHT: Dp = 38.dp

/**
 * Запас слева под системные кнопки окна.
 *
 * macOS размещает кнопки управления окном у левого края; их ширина
 * вместе с отступами — около 78 пунктов.
 */
private val TRAFFIC_LIGHTS_GAP: Dp = 78.dp

/**
 * Период проверки полноэкранного режима.
 */
private const val FULLSCREEN_POLL_INTERVAL_MS = 500L
