package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/**
 * Иконка интерфейса.
 *
 * @property commands команды пути в квадрате 24×24.
 */
data class ZaeIcon(val commands: String)

/**
 * Контурные иконки интерфейса ZAE.
 *
 * Иконки заданы командами пути в квадрате 24×24 — тем же приёмом, что и
 * логотип. Compose Multiplatform не умеет читать SVG из ресурсов, а
 * библиотека иконок ради двух-трёх символов тянет за собой лишнюю
 * зависимость, поэтому контуры живут в коде.
 *
 * Все иконки рисуются обводкой: форма задана контурами, а толщина
 * обводки задаётся отдельно, поэтому знак остаётся читаемым и при мелком,
 * и при крупном размере.
 *
 * Геометрия проверяется обычными тестами: команды пути разбираются как
 * текст, без графической реализации Compose.
 */
object ZaeIcons {

    /** Сторона квадрата, в котором заданы контуры иконок. */
    const val VIEWBOX_SIZE: Float = 24f

    /** Толщина обводки контура. */
    const val STROKE_WIDTH: Float = 1.8f

    /**
     * Настройки: три горизонтальные линии со смещёнными ручками.
     *
     * Знак читается как панель регулировок и не спорит с круглой кнопкой
     * соединения за место в шапке.
     */
    val SETTINGS: ZaeIcon = ZaeIcon(
        "M3,7 H21 " +
            "M3,12 H21 " +
            "M3,17 H21 " +
            "M8,5 A2,2 0 1,1 8,9 A2,2 0 1,1 8,5 Z " +
            "M16,10 A2,2 0 1,1 16,14 A2,2 0 1,1 16,10 Z " +
            "M10,15 A2,2 0 1,1 10,19 A2,2 0 1,1 10,15 Z",
    )

    /**
     * Сопряжение: две связанные рамки.
     *
     * Символизирует обмен конфигурациями между устройствами: рамка
     * устройства и рамка второго устройства рядом.
     */
    val PAIRING: ZaeIcon = ZaeIcon(
        "M3,9 H8 A2,2 0 0,1 10,11 V19 A2,2 0 0,1 8,21 H3 A2,2 0 0,1 1,19 V11 A2,2 0 0,1 3,9 Z " +
            "M16,3 H21 A2,2 0 0,1 23,5 V13 A2,2 0 0,1 21,15 H16 A2,2 0 0,1 14,13 V5 A2,2 0 0,1 16,3 Z",
    )

    /**
     * Импорт: стрелка вниз над подставкой.
     */
    val IMPORT: ZaeIcon = ZaeIcon(
        "M12,3 V13 " +
            "M8,9 L12,13 L16,9 " +
            "M4,15 V19 A2,2 0 0,0 6,21 H18 A2,2 0 0,0 20,19 V15",
    )

    /**
     * Обновление: круговая стрелка.
     */
    val REFRESH: ZaeIcon = ZaeIcon(
        "M16,5.07 A8,8 0 1,1 5.07,8 " +
            "M12.54,3.07 L16,5.07 L14,8.53"
    )

    /**
     * Список туннелей: три линии со скруглёнными концами.
     */
    val TUNNELS: ZaeIcon = ZaeIcon(
        "M4,6 H20 " +
            "M4,12 H20 " +
            "M4,18 H20",
    )

    /**
     * Назад: стрелка влево.
     */
    val BACK: ZaeIcon = ZaeIcon(
        "M20,12 H4 " +
            "M10,6 L4,12 L10,18",
    )

    /**
     * Скрыть окно: стрелка вниз к полосе.
     */
    val HIDE_WINDOW: ZaeIcon = ZaeIcon(
        "M6,9 L12,15 L18,9 " +
            "M4,19 H20",
    )

    /**
     * Выход: круг с разрывом и вертикальной чертой.
     */
    val QUIT: ZaeIcon = ZaeIcon(
        "M16,5.07 A8,8 0 1,1 8,5.07"
    )

    /**
     * Подключение: круг с чертой сверху.
     */
    val CONNECT: ZaeIcon = ZaeIcon(
        "M12,3 V10 " +
            "M16,5.07 A8,8 0 1,1 8,5.07"
    )

    /**
     * Отключение: круг без черты.
     */
    val DISCONNECT: ZaeIcon = ZaeIcon(
        "M12,4 A8,8 0 1,0 12,20 A8,8 0 1,0 12,4"
    )

    /**
     * Отключить все: круг с чертой и перечёркнутой линией.
     */
    val DISCONNECT_ALL: ZaeIcon = ZaeIcon(
        "M12,4 A8,8 0 1,0 12,20 A8,8 0 1,0 12,4 " +
            "M6.5,6.5 L17.5,17.5"
    )

    /**
     * Конфигурации: лист со сгибом.
     */
    val CONFIGS: ZaeIcon = ZaeIcon(
        "M7,3 H15 L19,7 V21 A1,1 0 0,1 18,22 H7 A1,1 0 0,1 6,21 V4 A1,1 0 0,1 7,3 Z " +
            "M15,3 V7 H19",
    )

    /**
     * Удаление: крест.
     */
    val DELETE: ZaeIcon = ZaeIcon(
        "M6,6 L18,18 " +
            "M18,6 L6,18",
    )

    /**
     * Все иконки набора.
     *
     * Список нужен проверкам геометрии: иконки задаются текстом, и
     * убедиться, что каждая помещается в квадрат, можно только перебрав
     * их все.
     */
    val all: List<ZaeIcon> = listOf(
        SETTINGS,
        PAIRING,
        IMPORT,
        REFRESH,
        TUNNELS,
        BACK,
        HIDE_WINDOW,
        QUIT,
        CONNECT,
        DISCONNECT,
        DISCONNECT_ALL,
        CONFIGS,
        DELETE,
    )
}

/**
 * Рисует иконку.
 *
 * Контур масштабируется в отведённый квадрат и рисуется обводкой
 * одинаковой толщины: так иконка выглядит одинаково при любом размере.
 *
 * @param icon иконка.
 * @param modifier модификатор макета.
 * @param tint цвет контура.
 * @param strokeWidth толщина обводки в единицах квадрата 24×24.
 */
@Composable
fun ZaeIconImage(
    icon: ZaeIcon,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
    strokeWidth: Float = ZaeIcons.STROKE_WIDTH,
) {
    Canvas(modifier = modifier) {
        drawZaeIcon(icon = icon, tint = tint, strokeWidth = strokeWidth)
    }
}

/**
 * Рисует иконку в текущем холсте.
 *
 * Размер иконки всегда квадратный: иначе контур сжимается по одной из
 * осей и знак становится неузнаваемым.
 */
private fun DrawScope.drawZaeIcon(
    icon: ZaeIcon,
    tint: Color,
    strokeWidth: Float,
) {
    val side = minOf(size.width, size.height)
    if (side <= 0f) {
        return
    }
    val scaleFactor = side / ZaeIcons.VIEWBOX_SIZE
    val offsetX = (size.width - side) / 2f
    val offsetY = (size.height - side) / 2f

    translate(offsetX, offsetY) {
        scale(scaleFactor, scaleFactor, pivot = Offset.Zero) {
            drawPath(
                path = icon.buildPath(),
                color = tint,
                style = Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}

/**
 * Строит путь иконки.
 *
 * Разбор строки каждый раз заново: иконок в интерфейсе единицы, а
 * кеширование потребовало бы держать изменяемое состояние в общем коде.
 *
 * @return готовый путь.
 */
internal fun ZaeIcon.buildPath(): Path =
    PathParser().parsePathString(commands).toPath()
