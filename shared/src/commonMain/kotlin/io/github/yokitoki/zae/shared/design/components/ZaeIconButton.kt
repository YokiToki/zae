package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Кнопка-иконка.
 *
 * Общая часть шапок macOS и Android TV: знак без подписи, у кнопки есть
 * описание для программ экранного доступа. Подсказка на macOS и фокус с
 * пульта на TV добавляются платформенными обёртками — сама кнопка от
 * платформы не зависит.
 *
 * @param icon иконка кнопки.
 * @param label описание кнопки для программ экранного доступа.
 * @param onClick действие по нажатию.
 * @param modifier модификатор макета.
 * @param tint цвет иконки.
 * @param enabled активна ли кнопка.
 * @param size сторона кнопки.
 * @param iconSize размер иконки.
 * @param backgroundColor цвет подложки кнопки.
 * @param borderColor цвет рамки кнопки.
 */
@Composable
fun ZaeIconButton(
    icon: ZaeIcon,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    enabled: Boolean = true,
    size: Dp = ZaeIconButtonDefaults.Size,
    iconSize: Dp = ZaeIconButtonDefaults.IconSize,
    backgroundColor: Color = Color.Transparent,
    borderColor: Color = Color.Transparent,
) {
    val shape = RoundedCornerShape(ZaeIconButtonDefaults.CornerRadius)
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .size(size)
            .background(backgroundColor, shape)
            .border(ZaeIconButtonDefaults.BorderWidth, borderColor, shape)
            .clickable(
                interactionSource = interactionSource,
                enabled = enabled,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        ZaeIconImage(
            icon = icon,
            modifier = Modifier.size(iconSize),
            tint = tint,
        )
    }
}

/**
 * Размеры кнопки-иконки.
 */
object ZaeIconButtonDefaults {

    /** Сторона кнопки. */
    val Size: Dp = 32.dp

    /** Размер иконки внутри кнопки. */
    val IconSize: Dp = 20.dp

    /** Толщина рамки кнопки. */
    val BorderWidth: Dp = 1.dp

    /** Скругление кнопки. */
    val CornerRadius: Dp = 8.dp
}
