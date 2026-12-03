package io.github.yokitoki.zae.shared.design.components

import androidx.compose.ui.graphics.toArgb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки логотипа и баннера приложения.
 *
 * Геометрия задана командами пути, поэтому проверяется она разбором этих
 * команд: изменение координат ломает тест.
 */
class ZaeLogoTest {

    @Test
    fun `пропорции исходного вектора сохранены`() {
        assertEquals(320f, ZaeLogoPaths.VIEWBOX_WIDTH)
        assertEquals(180f, ZaeLogoPaths.VIEWBOX_HEIGHT)
    }

    @Test
    fun `цвета логотипа совпадают с палитрой прототипа`() {
        assertEquals(0xFF111318.toInt(), ZaeLogoColors.BACKGROUND.toArgb())
        assertEquals(0xFFAFC6FF.toInt(), ZaeLogoColors.ACCENT.toArgb())
    }

    @Test
    fun `знак задан двумя стрелками`() {
        val commands = ZaeLogoPaths.MARK_COMMANDS

        assertEquals(2, commands.count { it == 'M' }, "Знак должен состоять из двух контуров")
        assertTrue(commands.contains("H99.583"))
        assertTrue(commands.contains("H72.417"))
    }

    @Test
    fun `леттеринг содержит три глифа`() {
        val commands = ZaeLogoPaths.LETTERING_COMMANDS

        // Три глифа: Z, A с дыркой и E.
        assertEquals(4, commands.count { it == 'M' }, "Ожидались контуры Z, A (с дыркой) и E")
        assertTrue(commands.contains("M146,61"))
        assertTrue(commands.contains("M227.6,61"))
    }

    @Test
    fun `знак помещается в объявленные границы`() {
        val bounds = pathBounds(ZaeLogoPaths.MARK_COMMANDS)

        assertTrue(
            bounds.left >= ZaeLogoPaths.MARK_LEFT - 1f,
            "Контур выходит за левую границу: ${bounds.left}",
        )
        assertTrue(
            bounds.right <= ZaeLogoPaths.MARK_RIGHT + 1f,
            "Контур выходит за правую границу: ${bounds.right}",
        )
        assertTrue(
            bounds.top >= ZaeLogoPaths.MARK_TOP - 1f,
            "Контур выходит за верхнюю границу: ${bounds.top}",
        )
        assertTrue(
            bounds.bottom <= ZaeLogoPaths.MARK_BOTTOM + 1f,
            "Контур выходит за нижнюю границу: ${bounds.bottom}",
        )
    }

    @Test
    fun `леттеринг занимает правую часть вектора`() {
        val bounds = pathBounds(ZaeLogoPaths.LETTERING_COMMANDS)

        assertTrue(bounds.left >= ZaeLogoPaths.LETTERING_LEFT - 1f, "Леттеринг начинается левее: ${bounds.left}")
        assertTrue(bounds.right <= ZaeLogoPaths.LETTERING_RIGHT + 1f, "Леттеринг заканчивается правее: ${bounds.right}")
        assertTrue(bounds.top >= ZaeLogoPaths.LETTERING_TOP - 1f, "Леттеринг выше: ${bounds.top}")
        assertTrue(bounds.bottom <= ZaeLogoPaths.LETTERING_BOTTOM + 1f, "Леттеринг ниже: ${bounds.bottom}")
    }

    @Test
    fun `ключевые точки знака совпадают с исходным вектором`() {
        val bounds = pathBounds(ZaeLogoPaths.MARK_COMMANDS)

        // Опорные вершины исходного вектора: точки перегиба дуг.
        assertEquals(51.23f, bounds.left, 0.1f)
        assertEquals(120.77f, bounds.right, 0.1f)
        assertEquals(58f, bounds.top, 0.5f)
        assertEquals(122f, bounds.bottom, 0.5f)
    }

    /**
     * Границы пути, посчитанные разбором команд.
     *
     * Разбор нужен вместо `Path.getBounds()`: путь Compose требует
     * зарегистрированной графической реализации, которой в обычных
     * тестах нет.
     */
    private fun pathBounds(commands: String): Bounds {
        val tokens = Regex("[MCZHL]|-?\\d+\\.?\\d*").findAll(commands).map { it.value }.toList()
        var index = 0
        var current = Point(0f, 0f)
        var start = current
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE

        fun include(point: Point) {
            left = minOf(left, point.x)
            right = maxOf(right, point.x)
            top = minOf(top, point.y)
            bottom = maxOf(bottom, point.y)
        }

        while (index < tokens.size) {
            when (tokens[index]) {
                "M" -> {
                    current = Point(tokens[index + 1].toFloat(), tokens[index + 2].toFloat())
                    start = current
                    include(current)
                    index += 3
                }

                "L" -> {
                    current = Point(tokens[index + 1].toFloat(), tokens[index + 2].toFloat())
                    include(current)
                    index += 3
                }

                "H" -> {
                    current = Point(tokens[index + 1].toFloat(), current.y)
                    include(current)
                    index += 2
                }

                "C" -> {
                    val control1 = Point(tokens[index + 1].toFloat(), tokens[index + 2].toFloat())
                    val control2 = Point(tokens[index + 3].toFloat(), tokens[index + 4].toFloat())
                    val end = Point(tokens[index + 5].toFloat(), tokens[index + 6].toFloat())
                    val curve = cubic(current, control1, control2, end)
                    curve.forEach { include(it) }
                    current = end
                    index += 7
                }

                "Z" -> {
                    current = start
                    index += 1
                }

                else -> index += 1
            }
        }

        return Bounds(left, right, top, bottom)
    }

    /**
     * Точки кубической кривой Безье.
     */
    private fun cubic(from: Point, control1: Point, control2: Point, to: Point): List<Point> {
        val steps = 64
        return (0..steps).map { step ->
            val t = step.toFloat() / steps
            val inverse = 1f - t
            Point(
                x = inverse * inverse * inverse * from.x +
                    3f * inverse * inverse * t * control1.x +
                    3f * inverse * t * t * control2.x +
                    t * t * t * to.x,
                y = inverse * inverse * inverse * from.y +
                    3f * inverse * inverse * t * control1.y +
                    3f * inverse * t * t * control2.y +
                    t * t * t * to.y,
            )
        }
    }

    /**
     * Точка плоскости исходного вектора.
     */
    private data class Point(val x: Float, val y: Float)

    /**
     * Границы контура.
     */
    private data class Bounds(
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float,
    )
}
