package io.github.yokitoki.zae.shared.design.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.PathParser
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Анимация орбитального индикатора.
 *
 * Непрерывные анимации — вращение дуги и движение спутника — отключаются
 * в режиме экономии энергии, а статичная дуга остаётся: она несёт
 * информацию о состоянии, а не украшает интерфейс.
 *
 * @param STATIC индикатор неподвижен.
 * @param SWEEP по орбите идёт дуга.
 * @param SATELLITE по орбите движется спутник.
 */
enum class OrbitAnimation {
    STATIC,
    SWEEP,
    SATELLITE,
}

/**
 * Анимация для фазы индикатора.
 *
 * @param reducedMotion признак ограниченного бюджета анимаций.
 * @return анимация индикатора.
 */
fun OrbitPhase.animation(reducedMotion: Boolean): OrbitAnimation = when (this) {
    OrbitPhase.CONNECTING -> if (reducedMotion) OrbitAnimation.STATIC else OrbitAnimation.SWEEP
    OrbitPhase.CONNECTED -> if (reducedMotion) OrbitAnimation.STATIC else OrbitAnimation.SATELLITE
    OrbitPhase.IDLE,
    OrbitPhase.ERROR,
    -> OrbitAnimation.STATIC
}

/**
 * Фаза индикатора для состояния туннеля.
 *
 * Фаза определяет, что именно рисуется: дугу, спутник или знак ошибки.
 *
 * @param state состояние туннеля.
 * @return фаза индикатора.
 */
fun TunnelState.toOrbitPhase(): OrbitPhase = when (this) {
    TunnelState.CONNECTED -> OrbitPhase.CONNECTED
    TunnelState.CONNECTING,
    TunnelState.AUTHENTICATING,
    TunnelState.DISCONNECTING,
    -> OrbitPhase.CONNECTING
    TunnelState.ERROR -> OrbitPhase.ERROR
    TunnelState.IDLE -> OrbitPhase.IDLE
}

/**
 * Орбитальный индикатор состояния туннеля.
 *
 * Мотив взят из прототипа: кольцо-орбита, по которому идёт дуга при
 * подключении, а на активном соединении — спутник. В центре на телевизоре
 * рисуется щит, который при подключении становится акцентным и показывает
 * галочку.
 *
 * Индикатор — общий компонент обеих платформ: настольная версия рисует
 * его уменьшенным, в строке профиля, телевизорная — крупным, на главном
 * экране.
 *
 * @param state состояние туннеля.
 * @param modifier модификатор макета.
 * @param showCenter рисовать ли щит в центре: на телевизоре он нужен,
 *   в строке профиля настольной версии — нет.
 * @param reducedMotion признак ограниченного бюджета анимаций: непрерывное
 *   вращение при нём отключается, статичная дуга остаётся.
 */
@Composable
fun OrbitIndicator(
    state: TunnelState,
    modifier: Modifier = Modifier,
    showCenter: Boolean = false,
    reducedMotion: Boolean = false,
) {
    val tokens = zaeTokens()
    val colors = tokens.colors

    val phase = state.toOrbitPhase()

    val animation = phase.animation(reducedMotion)

    val rotation = if (animation == OrbitAnimation.SWEEP) {
        val transition = rememberInfiniteTransition(label = "orbit-sweep")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbit-sweep-rotation",
        ).value
    } else {
        0f
    }

    val satelliteAngle = if (animation == OrbitAnimation.SATELLITE) {
        val transition = rememberInfiniteTransition(label = "orbit-satellite")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 9000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "orbit-satellite-angle",
        ).value
    } else {
        0f
    }

    Canvas(modifier = modifier) {
        // Геометрия исходного вектора: холст 200×200, орбита радиусом 80.
        val unit = size.minDimension / 200f
        val center = Offset(size.width / 2f, size.height / 2f)
        val orbitRadius = 80f * unit
        val strokeWidth = 6f * unit

        drawCircle(
            color = colors.controlBorder,
            radius = orbitRadius,
            center = center,
            style = Stroke(width = strokeWidth),
        )

        when (phase) {
            OrbitPhase.CONNECTING -> drawSweep(
                center = center,
                radius = orbitRadius,
                strokeWidth = strokeWidth,
                rotation = rotation,
                color = colors.primary,
            )

            OrbitPhase.CONNECTED -> {
                drawSatellite(
                    center = center,
                    radius = orbitRadius,
                    satelliteRadius = 11f * unit,
                    angle = satelliteAngle,
                    color = colors.primary,
                )
            }

            OrbitPhase.ERROR -> drawArc(
                color = colors.danger,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(center.x - orbitRadius, center.y - orbitRadius),
                size = Size(orbitRadius * 2f, orbitRadius * 2f),
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )

            OrbitPhase.IDLE -> Unit
        }

        if (showCenter) {
            drawCenter(
                center = center,
                unit = unit,
                shieldColor = if (phase == OrbitPhase.IDLE) colors.muted else colors.primary,
                checkVisible = phase == OrbitPhase.CONNECTED,
                checkColor = colors.primary,
                centerColor = colors.surface,
            )
        }
    }
}

/**
 * Фазы индикатора.
 */
enum class OrbitPhase {
    /** Туннель отключён. */
    IDLE,

    /** Идёт подключение. */
    CONNECTING,

    /** Туннель подключён. */
    CONNECTED,

    /** Ошибка подключения. */
    ERROR,
}

/**
 * Дуга, бегущая по орбите.
 *
 * Длина дуги взята из прототипа: она заметно короче круга, поэтому видно,
 * что дуга движется, а не просто кольцо.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSweep(
    center: Offset,
    radius: Float,
    strokeWidth: Float,
    rotation: Float,
    color: Color,
) {
    drawArc(
        color = color,
        startAngle = rotation - 90f,
        sweepAngle = 80f,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
    )
}

/**
 * Спутник на орбите.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSatellite(
    center: Offset,
    radius: Float,
    satelliteRadius: Float,
    angle: Float,
    color: Color,
) {
    val radians = Math.toRadians((angle - 90f).toDouble())
    val position = Offset(
        x = center.x + radius * cos(radians).toFloat(),
        y = center.y + radius * sin(radians).toFloat(),
    )

    drawCircle(color = color, radius = satelliteRadius, center = position)
}

/**
 * Щит в центре орбиты с галочкой активного соединения.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCenter(
    center: Offset,
    unit: Float,
    shieldColor: Color,
    checkVisible: Boolean,
    checkColor: Color,
    centerColor: Color,
) {
    // Подложка под щитом: она закрывает кольцо орбиты.
    drawCircle(color = centerColor, radius = 64f * unit, center = center)

    val shield = ZaeShieldPath.build(unit, center)
    drawPath(
        path = shield,
        color = shieldColor,
        style = Stroke(width = 5f * unit),
    )

    if (checkVisible) {
        val check = ZaeShieldPath.buildCheck(unit, center)
        drawPath(
            path = check,
            color = checkColor,
            style = Stroke(width = 5f * unit, cap = StrokeCap.Round),
        )
    }
}

/**
 * Контуры щита и галочки.
 *
 * Геометрия взята из прототипа и приведена к началу координат: исходные
 * команды заданы в системе 200×200 с центром в точке 100,100.
 */
object ZaeShieldPath {

    /** Контур щита в координатах прототипа. */
    const val SHIELD = "M100 67 126 78v20c0 16-10 27-26 35-16-8-26-19-26-35V78Z"

    /** Контур галочки в координатах прототипа. */
    const val CHECK = "m88 99 8 8 16-17"

    /**
     * Строит контур щита.
     *
     * @param unit масштаб: единица исходной системы координат.
     * @param center центр орбиты.
     */
    fun build(unit: Float, center: Offset): Path =
        PathParser().parsePathString(SHIELD).toPath().apply {
            transform(androidx.compose.ui.graphics.Matrix().also {
                it.translate(-100f, -100f)
                it.scale(unit, unit)
                it.translate(center.x, center.y)
            })
        }

    /**
     * Строит контур галочки.
     *
     * @param unit масштаб: единица исходной системы координат.
     * @param center центр орбиты.
     */
    fun buildCheck(unit: Float, center: Offset): Path =
        PathParser().parsePathString(CHECK).toPath().apply {
            transform(androidx.compose.ui.graphics.Matrix().also {
                it.translate(-100f, -100f)
                it.scale(unit, unit)
                it.translate(center.x, center.y)
            })
        }
}
