package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState

/**
 * Круглая кнопка соединения.
 *
 * Основа для анимаций milestone M4: компонент уже рисует кольцо
 * прогресса и различает состояния, поэтому анимацию можно будет добавить,
 * не меняя разметку экранов.
 *
 * @param state состояние туннеля: от него зависит цвет и вид кольца.
 * @param progress прогресс подключения от 0 до 1; при `null` кольцо
 *   показывается сплошным.
 * @param onClick обработчик нажатия.
 */
@Composable
fun ConnectButton(
    state: TunnelState,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val tokens = zaeTokens()
    val colors = tokens.colors

    val ringColor = connectButtonRingColor(state, tokens)

    val trackColor = colors.outline.copy(alpha = 0.35f)

    Box(
        modifier = modifier
            .size(tokens.sizes.connectButtonSize)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(tokens.sizes.connectButtonSize)) {
            val strokeWidth = tokens.sizes.connectButtonSize.value * 0.06f
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)

            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )

            if (progress != null) {
                drawArc(
                    color = ringColor,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
            } else {
                drawCircle(
                    color = ringColor,
                    radius = (size.minDimension - strokeWidth * 3f) / 2f,
                    style = Stroke(width = strokeWidth),
                )
            }
        }
    }
}

/**
 * Цвет кольца кнопки для состояния.
 *
 * Вынесено отдельно, чтобы логика была проверяемой без Compose-иерархии.
 */
internal fun connectButtonRingColor(
    state: TunnelState,
    tokens: io.github.yokitoki.zae.shared.design.ZaeTokens,
): Color =
    when (state) {
        TunnelState.CONNECTED -> tokens.colors.success
        TunnelState.ERROR -> tokens.colors.error
        TunnelState.CONNECTING,
        TunnelState.AUTHENTICATING,
        TunnelState.DISCONNECTING,
        -> tokens.colors.warning
        TunnelState.IDLE -> tokens.colors.primary
    }
