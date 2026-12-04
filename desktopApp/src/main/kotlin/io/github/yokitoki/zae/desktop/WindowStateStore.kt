package io.github.yokitoki.zae.desktop

import java.io.File
import java.util.Properties

/**
 * Геометрия окна приложения.
 *
 * Размер задан в логических единицах (dp), а позиция — в пикселях экрана:
 * позиция должна быть физической, иначе на Retina окно открывалось бы не
 * там, где его закрыли.
 *
 * @property widthDp ширина окна в логических единицах.
 * @property heightDp высота окна в логических единицах.
 * @property xPx горизонтальная позиция окна; `null` — позиция не задана.
 * @property yPx вертикальная позиция окна; `null` — позиция не задана.
 */
data class WindowGeometry(
    val widthDp: Int,
    val heightDp: Int,
    val xPx: Int?,
    val yPx: Int?,
)

/**
 * Хранилище геометрии окна.
 *
 * Размер и позиция окна сохраняются между запусками: приложение открывается
 * там же, где его закрыли. Файл лежит в каталоге данных пользователя и
 * не влияет на работу приложения, если он недоступен.
 *
 * Ширина при загрузке ограничивается прототипной: окно приложения —
 * узкая вертикальная колонка, и широкое окно, оставшееся от прежних
 * версий, ломает раскладку шапки.
 *
 * @param file файл с сохранённой геометрией.
 */
class WindowStateStore(private val file: File) {

    /**
     * Читает сохранённую геометрию.
     *
     * @return геометрия окна либо `null`, если её нет или она некорректна.
     */
    fun load(): WindowGeometry? {
        if (!file.isFile) {
            return null
        }
        return runCatching {
            val properties = Properties()
            file.inputStream().use { properties.load(it) }
            val width = properties.getProperty(KEY_WIDTH_DP)?.toIntOrNull() ?: return null
            val height = properties.getProperty(KEY_HEIGHT_DP)?.toIntOrNull() ?: return null
            if (width <= 0 || height <= 0) {
                return null
            }
            WindowGeometry(
                widthDp = width.coerceAtMost(DesktopWindowDefaults.WidthDp),
                heightDp = height,
                xPx = properties.getProperty(KEY_X)?.toIntOrNull(),
                yPx = properties.getProperty(KEY_Y)?.toIntOrNull(),
            )
        }.getOrNull()
    }

    /**
     * Сохраняет геометрию окна.
     *
     * @param geometry геометрия окна.
     */
    fun save(geometry: WindowGeometry) {
        runCatching {
            file.parentFile?.mkdirs()
            val properties = Properties()
            properties.setProperty(KEY_WIDTH_DP, geometry.widthDp.toString())
            properties.setProperty(KEY_HEIGHT_DP, geometry.heightDp.toString())
            geometry.xPx?.let { properties.setProperty(KEY_X, it.toString()) }
            geometry.yPx?.let { properties.setProperty(KEY_Y, it.toString()) }
            file.outputStream().use { properties.store(it, "ZAE window geometry") }
        }
    }

    private companion object {
        /** Ключ ширины окна. */
        const val KEY_WIDTH_DP = "window.widthDp"

        /** Ключ высоты окна. */
        const val KEY_HEIGHT_DP = "window.heightDp"

        /** Ключ горизонтальной позиции окна. */
        const val KEY_X = "window.x"

        /** Ключ вертикальной позиции окна. */
        const val KEY_Y = "window.y"
    }
}
