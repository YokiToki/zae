package io.github.yokitoki.zae.shared.design.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.connect_button_cd_authenticating
import io.github.yokitoki.zae.shared.resources.connect_button_cd_connected
import io.github.yokitoki.zae.shared.resources.connect_button_cd_connecting
import io.github.yokitoki.zae.shared.resources.connect_button_cd_disconnecting
import io.github.yokitoki.zae.shared.resources.connect_button_cd_error
import io.github.yokitoki.zae.shared.resources.connect_button_cd_idle
import kotlin.math.PI
import kotlin.math.sin
import org.jetbrains.compose.resources.stringResource

/**
 * Круглая кнопка соединения.
 *
 * Внешний вид кнопки выводится только из состояния туннеля: локальных
 * флагов, расходящихся с реальным состоянием сессии, у компонента нет.
 * Поэтому внешнее событие ядра сразу отражается в кнопке, даже если UI не
 * получал прямого вызова.
 *
 * Анимации сопоставлены состояниям:
 * * `idle` — пульсация кольца;
 * * `connecting` — вращающийся дуг;
 * * `connected` — «дыхание» с градиентом;
 * * `error` — короткое покачивание.
 *
 * @param state состояние туннеля: от него зависит и вид кнопки, и анимация.
 * @param modifier модификатор макета.
 * @param progress прогресс подключения от 0 до 1; при `null` кольцо
 *   показывается сплошным.
 * @param enabled доступна ли кнопка.
 * @param reducedMotion признак ограниченного бюджета анимаций; непрерывные
 *   эффекты при нём отключаются, разовые — сохраняются.
 * @param onClick обработчик нажатия.
 */
@Composable
fun ConnectButton(
    state: TunnelState,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    enabled: Boolean = true,
    reducedMotion: Boolean = false,
    onClick: () -> Unit,
) {
    val tokens = zaeTokens()
    val colors = tokens.colors

    val visualState = state.toConnectButtonVisualState()
    val animation = connectButtonAnimation(state, reducedMotion)
    val ringColor = connectButtonRingColor(state, tokens)

    val description = stringResource(state.toConnectButtonDescription().descriptionResource())

    // Непрерывные эффекты ведутся вручную через Animatable: так анимация
    // действительно останавливается при смене состояния, а не продолжает
    // крутиться в фоне. Это важно для слабых TV-устройств.
    val pulse = remember { Animatable(0f) }
    val spin = remember { Animatable(0f) }
    val breathe = remember { Animatable(0f) }

    LaunchedEffect(animation) {
        when (animation) {
            ConnectButtonAnimation.PULSE -> {
                while (true) {
                    pulse.snapTo(0f)
                    pulse.animateTo(1f, tween(durationMillis = 700, easing = FastOutSlowInEasing))
                    pulse.animateTo(0f, tween(durationMillis = 700, easing = FastOutSlowInEasing))
                }
            }

            ConnectButtonAnimation.SPINNING_ARC -> {
                while (true) {
                    spin.snapTo(0f)
                    spin.animateTo(360f, tween(durationMillis = 1100, easing = LinearEasing))
                }
            }

            ConnectButtonAnimation.BREATHE -> {
                while (true) {
                    breathe.snapTo(0f)
                    breathe.animateTo(1f, tween(durationMillis = 1100, easing = FastOutSlowInEasing))
                    breathe.animateTo(0f, tween(durationMillis = 1100, easing = FastOutSlowInEasing))
                }
            }

            ConnectButtonAnimation.NONE,
            ConnectButtonAnimation.SHAKE,
            -> Unit
        }
    }

    // Значения читаются в фазе композиции: так перерисовка кнопки
    // происходит синхронно с изменением анимации.
    val pulseValue = pulse.value
    val spinValue = spin.value
    val breatheValue = breathe.value

    // Покачивание при ошибке — разовый эффект: он запускается один раз при
    // входе в состояние ошибки и не требует постоянной анимации.
    val shake = remember { Animatable(0f) }
    LaunchedEffect(state) {
        if (state == TunnelState.ERROR) {
            shake.snapTo(0f)
            shake.animateTo(1f, animationSpec = tween(durationMillis = 420))
        }
    }
    val shakeOffset = if (animation == ConnectButtonAnimation.SHAKE) {
        val phase = shake.value
        sin(phase * PI.toFloat() * 4f) * (1f - phase) * tokens.sizes.connectButtonSize.value * 0.04f
    } else {
        0f
    }

    // Фокус виден явно: на телевизоре это единственный способ понять,
    // какой элемент выбран, — по наведению там нет курсора.
    var focused by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(tokens.sizes.connectButtonSize)
            .graphicsLayer { translationX = shakeOffset }
            .clip(CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(tokens.sizes.connectButtonSize)) {
            val strokeWidth = size.minDimension * 0.06f
            val inset = strokeWidth / 2f
            val arcSize = Size(size.width - strokeWidth, size.height - strokeWidth)

            drawArc(
                color = trackColor(colors.outline),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )

            when (visualState) {
                ConnectButtonVisualState.IDLE -> drawIdleRing(
                    ringColor = ringColor,
                    pulse = pulseValue,
                    strokeWidth = strokeWidth,
                    inset = inset,
                    arcSize = arcSize,
                )

                ConnectButtonVisualState.CONNECTING -> drawConnectingRing(
                    ringColor = ringColor,
                    spin = spinValue,
                    strokeWidth = strokeWidth,
                    inset = inset,
                    arcSize = arcSize,
                    progress = progress,
                )

                ConnectButtonVisualState.CONNECTED -> drawConnectedRing(
                    ringColor = ringColor,
                    breathe = breatheValue,
                    strokeWidth = strokeWidth,
                    inset = inset,
                    arcSize = arcSize,
                )

                ConnectButtonVisualState.ERROR -> drawErrorRing(
                    ringColor = ringColor,
                    strokeWidth = strokeWidth,
                    inset = inset,
                    arcSize = arcSize,
                )
            }

            if (focused) {
                // Внешнее кольцо фокуса: оно рисуется поверх основного,
                // чтобы не теряться на однотонной заливке.
                drawCircle(
                    color = colors.primary,
                    radius = size.minDimension / 2f,
                    style = Stroke(width = strokeWidth * 0.75f),
                )
            }
        }
    }
}

/**
 * Цвет фонового кольца.
 */
private fun trackColor(outline: Color): Color = outline.copy(alpha = 0.35f)

/**
 * Кольцо в состоянии покоя: сплошное, с пульсацией прозрачности.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawIdleRing(
    ringColor: Color,
    pulse: Float,
    strokeWidth: Float,
    inset: Float,
    arcSize: Size,
) {
    drawCircle(
        color = ringColor.copy(alpha = 0.55f + 0.45f * pulse),
        radius = (size.minDimension - strokeWidth * 3f) / 2f,
        style = Stroke(width = strokeWidth),
    )
}

/**
 * Кольцо в состоянии подключения: вращающийся дуг; при известном прогрессе
 * дуг показывает долю выполнения.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawConnectingRing(
    ringColor: Color,
    spin: Float,
    strokeWidth: Float,
    inset: Float,
    arcSize: Size,
    progress: Float?,
) {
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
        return
    }

    drawArc(
        color = ringColor.copy(alpha = 0.35f),
        startAngle = spin,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = Offset(inset, inset),
        size = arcSize,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )
    drawArc(
        color = ringColor,
        startAngle = spin,
        sweepAngle = 110f,
        useCenter = false,
        topLeft = Offset(inset, inset),
        size = arcSize,
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )
}

/**
 * Кольцо активного туннеля: пульсирующий градиент.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawConnectedRing(
    ringColor: Color,
    breathe: Float,
    strokeWidth: Float,
    inset: Float,
    arcSize: Size,
) {
    val radius = (size.minDimension - strokeWidth * 3f) / 2f
    val center = Offset(size.width / 2f, size.height / 2f)
    val alpha = 0.45f + 0.55f * breathe

    drawCircle(
        brush = Brush.sweepGradient(
            colorStops = arrayOf(
                0f to ringColor.copy(alpha = alpha),
                0.5f to ringColor.copy(alpha = alpha * 0.35f),
                1f to ringColor.copy(alpha = alpha),
            ),
            center = center,
        ),
        radius = radius,
        style = Stroke(width = strokeWidth),
    )
}

/**
 * Кольцо в состоянии ошибки.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawErrorRing(
    ringColor: Color,
    strokeWidth: Float,
    inset: Float,
    arcSize: Size,
) {
    drawCircle(
        color = ringColor,
        radius = (size.minDimension - strokeWidth * 3f) / 2f,
        style = Stroke(width = strokeWidth),
    )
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

/**
 * Строка ресурса с описанием состояния кнопки.
 */
internal fun ConnectButtonDescription.descriptionResource(): org.jetbrains.compose.resources.StringResource =
    when (this) {
        ConnectButtonDescription.IDLE -> Res.string.connect_button_cd_idle
        ConnectButtonDescription.CONNECTING -> Res.string.connect_button_cd_connecting
        ConnectButtonDescription.AUTHENTICATING -> Res.string.connect_button_cd_authenticating
        ConnectButtonDescription.CONNECTED -> Res.string.connect_button_cd_connected
        ConnectButtonDescription.DISCONNECTING -> Res.string.connect_button_cd_disconnecting
        ConnectButtonDescription.ERROR -> Res.string.connect_button_cd_error
    }
