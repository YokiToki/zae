package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.ui.window.WindowScope
import io.github.yokitoki.zae.shared.design.components.ZaeBanner
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.screen_pairing_title
import io.github.yokitoki.zae.shared.resources.screen_settings_title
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
 * @param onOpenSettings действие кнопки настроек.
 * @param onOpenPairing действие кнопки сопряжения.
 */
@Composable
fun WindowScope.DesktopTitleBar(
    onOpenSettings: () -> Unit,
    onOpenPairing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fullscreen by rememberFullscreenState()

    // В полноэкранном режиме системные кнопки уезжают в верхнюю панель
    // macOS, и запас под них больше не нужен.
    val leadingGap = if (fullscreen) 0.dp else TRAFFIC_LIGHTS_GAP

    DesktopTitleBarContent(
        onOpenSettings = onOpenSettings,
        onOpenPairing = onOpenPairing,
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
 * @param onOpenSettings действие кнопки настроек.
 * @param onOpenPairing действие кнопки сопряжения.
 * @param leadingGap запас слева под системные кнопки окна.
 * @param modifier модификатор макета.
 * @param dragHandle область, перетаскивающая окно.
 */
@Composable
fun DesktopTitleBarContent(
    onOpenSettings: () -> Unit,
    onOpenPairing: () -> Unit,
    leadingGap: Dp,
    modifier: Modifier = Modifier,
    dragHandle: @Composable (Modifier) -> Unit,
) {
    val tokens = zaeTokens()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(TITLE_BAR_HEIGHT)
            .background(tokens.colors.background)
            .padding(horizontal = tokens.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(modifier = Modifier.width(leadingGap))

        // Пустая область заголовка перетаскивает окно.
        dragHandle(Modifier.weight(1f))

        ZaeBanner(
            modifier = Modifier.size(width = 96.dp, height = 54.dp),
            background = tokens.colors.background,
            accent = tokens.colors.primary,
        )

        dragHandle(Modifier.weight(1f))

        DesktopTitleBarButton(
            label = stringResource(Res.string.screen_pairing_title),
            onClick = onOpenPairing,
        )

        DesktopTitleBarButton(
            label = stringResource(Res.string.screen_settings_title),
            onClick = onOpenSettings,
        )
    }
}

/**
 * Кнопка в заголовке окна.
 *
 * Кнопка должна нажиматься, а не перетаскивать окно, поэтому нажатие
 * отменяет перетаскивание.
 *
 * @param label надпись на кнопке.
 * @param onClick действие по нажатию.
 */
@Composable
private fun DesktopTitleBarButton(
    label: String,
    onClick: () -> Unit,
) {
    val tokens = zaeTokens()

    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = tokens.colors.muted,
        modifier = Modifier
            .background(tokens.colors.background)
            .clickable(onClick = onClick)
            .padding(horizontal = tokens.spacing.small, vertical = tokens.spacing.extraSmall),
    )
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
