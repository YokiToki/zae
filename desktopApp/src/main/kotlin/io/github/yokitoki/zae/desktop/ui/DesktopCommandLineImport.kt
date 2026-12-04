package io.github.yokitoki.zae.desktop.ui

import java.io.File

/**
 * Разбор аргументов командной строки настольного приложения.
 *
 * Приложение умеет принимать путь к файлу конфигурации аргументом: это
 * способ открыть `.ovpn` из файлового менеджера («Открыть с помощью») и
 * способ проверить импорт в сборке — без окна и без диалога.
 *
 * Правила разбора вынесены в чистую функцию, чтобы их можно было
 * проверить без запуска приложения.
 */
object DesktopCommandLineImport {

    /**
     * Разбирает аргументы командной строки.
     *
     * @param args аргументы командной строки.
     * @return путь к файлу конфигурации, если он задан, иначе `null`.
     */
    fun parse(args: Array<String>): File? {
        for ((index, arg) in args.withIndex()) {
            when {
                // Путь идёт следующим аргументом: `ZAE файл.ovpn`.
                arg == "--import" && index + 1 < args.size -> return File(args[index + 1])

                // Путь идёт после знака «равно»: `ZAE --import=файл.ovpn`.
                arg.startsWith("--import=") -> {
                    val path = arg.removePrefix("--import=")
                    return if (path.isEmpty()) null else File(path)
                }
            }
        }
        return null
    }
}
