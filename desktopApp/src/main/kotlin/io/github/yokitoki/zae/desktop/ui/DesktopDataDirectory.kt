package io.github.yokitoki.zae.desktop.ui

import java.io.File

/**
 * Каталог данных настольного приложения.
 *
 * По умолчанию — `~/.zae`: база профилей, файлы конфигураций и сохранённая
 * геометрия окна.
 *
 * Каталог можно переопределить переменной окружения `ZAE_DATA_DIR`. Это
 * нужно для проверки собранного приложения: `user.home` на macOS берётся
 * из учётной записи пользователя и не подчиняется переменной `HOME`, поэтому
 * проверка не может указать приложению другой каталог иначе. Переопределение
 * не документируется как пользовательская настройка — это внутренний
 * механизм проверки.
 */
object DesktopDataDirectory {

    /**
     * Имя переменной окружения с переопределением каталога.
     */
    const val OVERRIDE_ENV: String = "ZAE_DATA_DIR"

    /**
     * Определяет каталог данных.
     *
     * @param env окружение приложения.
     * @param userHome домашний каталог пользователя.
     * @return каталог данных приложения.
     */
    fun resolve(env: Map<String, String>, userHome: String): File {
        val override = env[OVERRIDE_ENV]?.trim().orEmpty()
        val root = if (override.isEmpty()) {
            File(userHome, ".zae")
        } else {
            File(override)
        }
        root.mkdirs()
        return root
    }
}
