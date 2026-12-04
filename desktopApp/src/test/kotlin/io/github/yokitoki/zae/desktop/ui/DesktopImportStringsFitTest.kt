package io.github.yokitoki.zae.desktop.ui

import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.geom.AffineTransform
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Проверка того, что строки импорта помещаются в окно.
 *
 * Окно приложения узкое — 408 пикселей, — а строки импорта показываются
 * без ограничения числа строк, то есть переносятся. Обрезаться они не
 * могут, но могут выйти за пределы окна, если окажутся шире доступной
 * области: текст тогда наезжает на край и выглядит обрезанным.
 *
 * Проверка измеряет ширину каждой строки обеих локалей и сравнивает её с
 * шириной содержимого окна. Замер идёт по системному шрифту без
 * уменьшения: строки интерфейса набираются именно им.
 */
class DesktopImportStringsFitTest {

    @Test
    fun `строки импорта помещаются в окно в обеих локалях`() {
        val available = AVAILABLE_WIDTH_PX

        listOf(defaultFile(), ruFile()).forEach { file ->
            val values = valuesIn(file)

            IMPORT_KEYS.forEach { key ->
                val value = values[key]
                    ?: error("Ключ $key не найден в ${file.path}")
                assertTrue(value.isNotBlank(), "Строка $key в ${file.path} пустая")

                val width = textWidth(value)
                assertTrue(
                    width <= available,
                    "Строка $key в ${file.path} шире окна: ${width.toInt()} px при доступных $available px",
                )
            }
        }
    }

    /**
     * Ширина текста в пикселях при размере шрифта, которым набирается
     * содержимое окна.
     */
    private fun textWidth(text: String): Double {
        val context = FontRenderContext(AffineTransform(), true, true)
        return FONT.getStringBounds(text, context).width
    }

    /**
     * Возвращает соответствие «ключ — значение» из файла ресурсов.
     */
    private fun valuesIn(file: File): Map<String, String> {
        val text = file.readText()
        val result = linkedMapOf<String, String>()
        val pattern = Regex("""<string name="([^"]+)">(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

        pattern.findAll(text).forEach { match ->
            result[match.groupValues[1]] = match.groupValues[2]
        }
        return result
    }

    /** Файл ресурсов по умолчанию (английский). */
    private fun defaultFile(): File = locate("values/strings.xml")

    /** Файл русских ресурсов. */
    private fun ruFile(): File = locate("values-ru/strings.xml")

    /**
     * Ищет файл ресурсов общего модуля, поднимаясь по дереву каталогов.
     *
     * Рабочий каталог теста не зафиксирован Gradle, поэтому путь ищется
     * относительно корня проекта. У модуля `desktopApp` есть свои
     * ресурсы, поэтому ищутся именно общие — строки импорта лежат там.
     */
    private fun locate(relativePath: String): File {
        var directory: File? = File(".").absoluteFile

        while (directory != null) {
            val shared = File(directory, "shared/src/commonMain/composeResources/$relativePath")
            if (shared.exists()) {
                return shared
            }
            directory = directory.parentFile
        }
        error("Файл ресурсов не найден: $relativePath")
    }

    private companion object {
        /** Строки, относящиеся к импорту профиля. */
        val IMPORT_KEYS = listOf(
            "import_profile_action",
            "import_profile_hint",
            "import_profile_drop_hint",
            "import_profile_failed",
            "import_file_not_found",
            "import_file_not_a_file",
            "import_file_wrong_extension",
            "import_file_too_large",
            "import_file_unreadable",
        )

        /** Ширина окна: `DEFAULT_WIDTH_PX` в `Main.kt`. */
        const val WINDOW_WIDTH_PX = 408

        /** Отступы содержимого окна: `spacing.medium` с двух сторон. */
        const val HORIZONTAL_PADDING_PX = 24

        /** Размер шрифта содержимого: `bodyMedium`. */
        const val FONT_SIZE_PX = 14

        /** Доступная ширина содержимого окна. */
        const val AVAILABLE_WIDTH_PX = WINDOW_WIDTH_PX - HORIZONTAL_PADDING_PX

        /** Системный шрифт без уменьшения — им набирается содержимое окна. */
        val FONT = Font(Font.SANS_SERIF, Font.PLAIN, FONT_SIZE_PX)
    }
}
