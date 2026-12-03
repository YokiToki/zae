package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/**
 * Логотип и баннер приложения ZAE.
 *
 * Изображение задано вектором: тёмная подложка, светлый знак и леттеринг.
 * Compose-ресурсы не умеют читать SVG, поэтому контуры перенесены в код
 * как команды пути и рисуются векторно: изображение остаётся чётким при
 * любом размере и не требует растровых файлов в пакете.
 *
 * Команды пути хранятся отдельно от объекта [Path]: сам путь строится
 * только там, где доступна графическая реализация Compose, — то есть при
 * отрисовке. Так геометрия проверяется обычными тестами, без запуска
 * графического движка.
 *
 * Исходный вектор хранится в репозитории как эталон:
 * `docs/branding/zae-banner.svg`.
 */
object ZaeLogoPaths {

    /** Ширина исходного вектора. */
    const val VIEWBOX_WIDTH: Float = 320f

    /** Высота исходного вектора. */
    const val VIEWBOX_HEIGHT: Float = 180f

    /**
     * Команды пути знака: буква Z в форме двух встречных стрелок.
     *
     * Геометрия совпадает с исходным вектором: дуги заданы кубическими
     * кривыми Безье, как в SVG.
     */
    const val MARK_COMMANDS: String =
        "M89.583,58H99.583 " +
            "C117.256,58 125.503,72.327 118,90 " +
            "H102 C105.752,81.163 101.628,74 92.792,74 " +
            "H66.792Z " +
            "M82.417,122H72.417 " +
            "C54.744,122 46.497,107.673 54,90 " +
            "H70 C66.248,98.837 70.372,106 79.208,106 " +
            "H105.208Z"

    /**
     * Команды пути леттеринга ZAE.
     *
     * Буква A задана контуром с дыркой, поэтому заливка — even odd.
     */
    const val LETTERING_COMMANDS: String =
        "M146,61H180.4L176.917,74L148.343,106H168.343L164.859,119H130.459L133.943,106L162.517,74H142.517Z " +
            "M168.859,119L194,61H213.2L207.259,119H192.859L194.475,107H185.675L180.859,119Z " +
            "M190.758,94H196.358L199.185,73Z " +
            "M227.6,61H258.8L255.317,74H240.117L237.705,83H252.905L249.422,96H234.222L231.543,106H246.743L243.259,119H212.059Z"

    /** Границы знака в координатах исходного вектора. */
    const val MARK_LEFT: Float = 51f
    const val MARK_TOP: Float = 58f
    const val MARK_RIGHT: Float = 121f
    const val MARK_BOTTOM: Float = 122f

    /** Границы леттеринга в координатах исходного вектора. */
    const val LETTERING_LEFT: Float = 130f
    const val LETTERING_TOP: Float = 61f
    const val LETTERING_RIGHT: Float = 259f
    const val LETTERING_BOTTOM: Float = 119f

    /**
     * Строит путь по командам.
     */
    fun build(commands: String, evenOdd: Boolean = false): Path =
        PathParser().parsePathString(commands).toPath().apply {
            if (evenOdd) {
                fillType = PathFillType.EvenOdd
            }
        }
}

/**
 * Цвета логотипа.
 */
object ZaeLogoColors {
    /** Подложка. */
    val BACKGROUND: Color = Color(0xFF111318)

    /** Знак и леттеринг. */
    val ACCENT: Color = Color(0xFFAFC6FF)
}

/**
 * Баннер приложения: подложка, знак и леттеринг.
 *
 * Пропорции исходного вектора 320×180 сохраняются: изображение вписывается
 * в отведённую область целиком и не искажается.
 *
 * @param modifier модификатор макета.
 * @param background цвет подложки.
 * @param accent цвет знака и леттеринга.
 */
@Composable
fun ZaeBanner(
    modifier: Modifier = Modifier,
    background: Color = ZaeLogoColors.BACKGROUND,
    accent: Color = ZaeLogoColors.ACCENT,
) {
    Canvas(modifier = modifier) {
        drawBanner(background, accent)
    }
}

/**
 * Знак приложения без леттеринга.
 *
 * @param modifier модификатор макета.
 * @param background цвет подложки.
 * @param accent цвет знака.
 */
@Composable
fun ZaeLogoMark(
    modifier: Modifier = Modifier,
    background: Color = ZaeLogoColors.BACKGROUND,
    accent: Color = ZaeLogoColors.ACCENT,
) {
    Canvas(modifier = modifier) {
        drawMark(background, accent)
    }
}

/**
 * Рисует баннер в текущем холсте.
 *
 * Баннер вписывается в холст по меньшей из сторон и центрируется, поэтому
 * при любом соотношении сторон изображение не искажается.
 */
private fun DrawScope.drawBanner(background: Color, accent: Color) {
    val scale = minOf(
        size.width / ZaeLogoPaths.VIEWBOX_WIDTH,
        size.height / ZaeLogoPaths.VIEWBOX_HEIGHT,
    )
    val offset = Offset(
        x = (size.width - ZaeLogoPaths.VIEWBOX_WIDTH * scale) / 2f,
        y = (size.height - ZaeLogoPaths.VIEWBOX_HEIGHT * scale) / 2f,
    )

    drawRect(
        color = background,
        topLeft = offset,
        size = Size(
            ZaeLogoPaths.VIEWBOX_WIDTH * scale,
            ZaeLogoPaths.VIEWBOX_HEIGHT * scale,
        ),
    )

    translate(offset.x, offset.y) {
        scale(scale, scale) {
            drawPath(path = ZaeLogoPaths.build(ZaeLogoPaths.MARK_COMMANDS), color = accent)
            drawPath(
                path = ZaeLogoPaths.build(ZaeLogoPaths.LETTERING_COMMANDS, evenOdd = true),
                color = accent,
            )
        }
    }
}

/**
 * Рисует знак в текущем холсте.
 */
private fun DrawScope.drawMark(background: Color, accent: Color) {
    val width = ZaeLogoPaths.MARK_RIGHT - ZaeLogoPaths.MARK_LEFT
    val height = ZaeLogoPaths.MARK_BOTTOM - ZaeLogoPaths.MARK_TOP
    val scale = minOf(size.width / width, size.height / height)
    val offset = Offset(
        x = (size.width - width * scale) / 2f,
        y = (size.height - height * scale) / 2f,
    )

    drawRect(color = background)

    translate(offset.x - ZaeLogoPaths.MARK_LEFT * scale, offset.y - ZaeLogoPaths.MARK_TOP * scale) {
        scale(scale, scale) {
            drawPath(path = ZaeLogoPaths.build(ZaeLogoPaths.MARK_COMMANDS), color = accent)
        }
    }
}
