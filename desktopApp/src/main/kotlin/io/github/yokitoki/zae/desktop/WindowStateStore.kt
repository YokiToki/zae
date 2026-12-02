package io.github.yokitoki.zae.desktop

import java.io.File
import java.util.Properties

/**
 * Геометрия окна приложения.
 *
 * @property widthPx ширина окна в пикселях.
 * @property heightPx высота окна в пикселях.
 * @property xPx горизонтальная позиция окна; `null` — позиция не задана.
 * @property yPx вертикальная позиция окна; `null` — позиция не задана.
 */
data class WindowGeometry(
    val widthPx: Int,
    val heightPx: Int,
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
            val width = properties.getProperty(KEY_WIDTH)?.toIntOrNull() ?: return null
            val height = properties.getProperty(KEY_HEIGHT)?.toIntOrNull() ?: return null
            if (width <= 0 || height <= 0) {
                return null
            }
            WindowGeometry(
                widthPx = width,
                heightPx = height,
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
            properties.setProperty(KEY_WIDTH, geometry.widthPx.toString())
            properties.setProperty(KEY_HEIGHT, geometry.heightPx.toString())
            geometry.xPx?.let { properties.setProperty(KEY_X, it.toString()) }
            geometry.yPx?.let { properties.setProperty(KEY_Y, it.toString()) }
            file.outputStream().use { properties.store(it, "ZAE window geometry") }
        }
    }

    private companion object {
        /** Ключ ширины окна. */
        const val KEY_WIDTH = "window.width"

        /** Ключ высоты окна. */
        const val KEY_HEIGHT = "window.height"

        /** Ключ горизонтальной позиции окна. */
        const val KEY_X = "window.x"

        /** Ключ вертикальной позиции окна. */
        const val KEY_Y = "window.y"
    }
}
