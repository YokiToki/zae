package io.github.yokitoki.zae.desktop.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import io.github.yokitoki.zae.shared.design.components.ZaeIcon
import io.github.yokitoki.zae.shared.design.components.ZaeIconButton
import io.github.yokitoki.zae.shared.design.components.ZaeIconButtonDefaults

/**
 * Кнопка со значком на macOS.
 *
 * Общая кнопка из `:shared` показывает только знак, а на macOS действие
 * без подписи не всегда понятно: поэтому здесь кнопка обёрнута в
 * подсказку, которая появляется при наведении.
 *
 * Подсказка и знак показывают одно и то же действие, поэтому текст
 * подсказки одновременно служит описанием кнопки для программ экранного
 * доступа.
 *
 * @param icon значок кнопки.
 * @param label описание действия: подсказка и описание для экранного доступа.
 * @param onClick действие по нажатию.
 * @param modifier модификатор макета.
 * @param tint цвет значка.
 * @param enabled активна ли кнопка.
 * @param size сторона кнопки.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DesktopIconButton(
    icon: ZaeIcon,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    enabled: Boolean = true,
    size: Dp = ZaeIconButtonDefaults.Size,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        state = rememberTooltipState(),
    ) {
        ZaeIconButton(
            icon = icon,
            label = label,
            onClick = onClick,
            modifier = modifier,
            tint = tint,
            enabled = enabled,
            size = size,
        )
    }
}
