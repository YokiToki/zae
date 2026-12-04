package io.github.yokitoki.zae.shared.design.components

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Проверки геометрии иконок.
 *
 * Иконки заданы командами пути, поэтому проверяются разбором команд:
 * графическая реализация Compose в общих тестах недоступна, а знать,
 * что контур помещается в квадрат 24×24, нужно всегда — иначе знак
 * обрежется или наедет на соседний.
 */
class ZaeIconsTest {

    @Test
    fun `иконки помещаются в квадрат 24 на 24`() {
        ZaeIcons.all.forEach { icon ->
            val bounds = icon.bounds()

            assertTrue(
                bounds.minX >= -TOLERANCE,
                "Иконка выходит за левый край: $bounds",
            )
            assertTrue(
                bounds.minY >= -TOLERANCE,
                "Иконка выходит за верхний край: $bounds",
            )
            assertTrue(
                bounds.maxX <= ZaeIcons.VIEWBOX_SIZE + TOLERANCE,
                "Иконка выходит за правый край: $bounds",
            )
            assertTrue(
                bounds.maxY <= ZaeIcons.VIEWBOX_SIZE + TOLERANCE,
                "Иконка выходит за нижний край: $bounds",
            )
        }
    }

    @Test
    fun `иконка не пустая`() {
        ZaeIcons.all.forEach { icon ->
            val bounds = icon.bounds()

            assertTrue(
                bounds.maxX - bounds.minX > 1f && bounds.maxY - bounds.minY > 1f,
                "Иконка вырожденная: $bounds",
            )
        }
    }

    @Test
    fun `иконки набора различаются`() {
        val commands = ZaeIcons.all.map { it.commands }

        assertTrue(
            commands.toSet().size == commands.size,
            "В наборе есть одинаковые иконки",
        )
    }

    @Test
    fun `в командах только известные обозначения`() {
        val allowed = "MLHVCAZmlhvcaz"

        ZaeIcons.all.forEach { icon ->
            val letters = icon.commands.filter { it.isLetter() }

            letters.forEach { letter ->
                assertTrue(
                    letter in allowed,
                    "Неизвестная команда '$letter' в иконке",
                )
            }
        }
    }

    /**
     * Границы контура.
     *
     * @property minX левая граница.
     * @property minY верхняя граница.
     * @property maxX правая граница.
     * @property maxY нижняя граница.
     */
    private data class Bounds(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
    )

    /**
     * Считает границы контура иконки.
     *
     * Дуги переводятся в набор точек по параметризации SVG: конец дуги
     * пересчитывается в центр и углы, а углы перебираются шагом.
     */
    private fun ZaeIcon.bounds(): Bounds {
        val points = mutableListOf<Pair<Float, Float>>()
        val tokens = TOKEN.findAll(commands).map { it.value }.toList()

        var index = 0
        var command = 'M'
        var current = 0f to 0f
        var start = 0f to 0f

        fun number(): Float {
            val token = tokens[index]
            index += 1
            return token.toFloat()
        }

        while (index < tokens.size) {
            val token = tokens[index]
            if (token.first().isLetter()) {
                command = token.first()
                index += 1
                if (command == 'Z' || command == 'z') {
                    current = start
                }
                continue
            }

            when (command.uppercaseChar()) {
                'M' -> {
                    val x = number()
                    val y = number()
                    current = if (command.isLowerCase()) {
                        (current.first + x) to (current.second + y)
                    } else {
                        x to y
                    }
                    start = current
                    points += current
                    command = if (command.isLowerCase()) 'l' else 'L'
                }

                'L' -> {
                    val x = number()
                    val y = number()
                    current = if (command.isLowerCase()) {
                        (current.first + x) to (current.second + y)
                    } else {
                        x to y
                    }
                    points += current
                }

                'H' -> {
                    val x = number()
                    current = if (command.isLowerCase()) {
                        (current.first + x) to current.second
                    } else {
                        x to current.second
                    }
                    points += current
                }

                'V' -> {
                    val y = number()
                    current = if (command.isLowerCase()) {
                        current.first to (current.second + y)
                    } else {
                        current.first to y
                    }
                    points += current
                }

                'C' -> {
                    val values = List(6) { number() }
                    val control1 = values[0] to values[1]
                    val control2 = values[2] to values[3]
                    val end = values[4] to values[5]
                    points += cubicPoints(current, control1, control2, end)
                    current = end
                }

                'A' -> {
                    val values = List(7) { number() }
                    val end = values[5] to values[6]
                    points += arcPoints(
                        from = current,
                        to = end,
                        radiusX = values[0],
                        radiusY = values[1],
                        rotation = values[2],
                        largeArc = values[3] != 0f,
                        sweep = values[4] != 0f,
                    )
                    current = end
                }

                else -> error("Неизвестная команда: $command")
            }
        }

        val xs = points.map { it.first }
        val ys = points.map { it.second }

        return Bounds(
            minX = xs.min(),
            minY = ys.min(),
            maxX = xs.max(),
            maxY = ys.max(),
        )
    }

    /**
     * Точки кубической кривой Безье.
     */
    private fun cubicPoints(
        start: Pair<Float, Float>,
        control1: Pair<Float, Float>,
        control2: Pair<Float, Float>,
        end: Pair<Float, Float>,
    ): List<Pair<Float, Float>> = (1..STEPS).map { step ->
        val t = step.toFloat() / STEPS
        val inverse = 1f - t

        val x = inverse * inverse * inverse * start.first +
            3f * inverse * inverse * t * control1.first +
            3f * inverse * t * t * control2.first +
            t * t * t * end.first
        val y = inverse * inverse * inverse * start.second +
            3f * inverse * inverse * t * control1.second +
            3f * inverse * t * t * control2.second +
            t * t * t * end.second

        x to y
    }

    /**
     * Точки дуги.
     *
     * Пересчёт конца дуги в центр и углы — стандартная параметризация
     * SVG: без неё дугу нельзя ни нарисовать, ни проверить.
     */
    private fun arcPoints(
        from: Pair<Float, Float>,
        to: Pair<Float, Float>,
        radiusX: Float,
        radiusY: Float,
        rotation: Float,
        largeArc: Boolean,
        sweep: Boolean,
    ): List<Pair<Float, Float>> {
        val (x0, y0) = from
        val (x1, y1) = to

        if (radiusX == 0f || radiusY == 0f) {
            return listOf(to)
        }

        val phi = Math.toRadians(rotation.toDouble())
        val dx = (x0 - x1) / 2.0
        val dy = (y0 - y1) / 2.0
        val xPrime = cos(phi) * dx + sin(phi) * dy
        val yPrime = -sin(phi) * dx + cos(phi) * dy

        var rx = abs(radiusX.toDouble())
        var ry = abs(radiusY.toDouble())

        val lambda = xPrime * xPrime / (rx * rx) + yPrime * yPrime / (ry * ry)
        if (lambda > 1.0) {
            val scale = sqrt(lambda)
            rx *= scale
            ry *= scale
        }

        val sign = if (largeArc != sweep) 1.0 else -1.0
        val numerator = rx * rx * ry * ry - rx * rx * yPrime * yPrime - ry * ry * xPrime * xPrime
        val denominator = rx * rx * yPrime * yPrime + ry * ry * xPrime * xPrime
        val coefficient = sign * sqrt(max(0.0, numerator / denominator))

        val centerXPrime = coefficient * rx * yPrime / ry
        val centerYPrime = -coefficient * ry * xPrime / rx
        val centerX = cos(phi) * centerXPrime - sin(phi) * centerYPrime + (x0 + x1) / 2.0
        val centerY = sin(phi) * centerXPrime + cos(phi) * centerYPrime + (y0 + y1) / 2.0

        val startAngle = angle(1.0, 0.0, (xPrime - centerXPrime) / rx, (yPrime - centerYPrime) / ry)
        var delta = angle(
            (xPrime - centerXPrime) / rx,
            (yPrime - centerYPrime) / ry,
            (-xPrime - centerXPrime) / rx,
            (-yPrime - centerYPrime) / ry,
        )
        if (!sweep && delta > 0) {
            delta -= 2 * Math.PI
        } else if (sweep && delta < 0) {
            delta += 2 * Math.PI
        }

        return (1..STEPS).map { step ->
            val angle = startAngle + delta * step / STEPS
            val x = cos(phi) * rx * cos(angle) - sin(phi) * ry * sin(angle) + centerX
            val y = sin(phi) * rx * cos(angle) + cos(phi) * ry * sin(angle) + centerY

            x.toFloat() to y.toFloat()
        }
    }

    /**
     * Угол между двумя векторами.
     */
    private fun angle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val dot = ux * vx + uy * vy
        val length = sqrt(ux * ux + uy * uy) * sqrt(vx * vx + vy * vy)
        val value = if (length == 0.0) 0.0 else (dot / length).coerceIn(-1.0, 1.0)
        val result = kotlin.math.acos(value)

        return if (ux * vy - uy * vx < 0) -result else result
    }

    private companion object {
        /** Команда пути или число. */
        val TOKEN = Regex("[MLHVCAZmlhvcaz]|-?\\d*\\.?\\d+")

        /** Шаг аппроксимации кривых. */
        const val STEPS = 48

        /** Допуск при проверке границ. */
        const val TOLERANCE = 0.05f
    }
}
