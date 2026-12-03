package io.github.yokitoki.zae.desktop.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки паритета локализаций настольного модуля.
 *
 * У модуля `desktopApp` собственные строки интерфейса macOS: общий модуль
 * `:shared` о них не знает, поэтому паритет проверяется здесь отдельно.
 * Каждый ключ должен быть во всех трёх версиях, а версия по умолчанию —
 * английской.
 */
class DesktopLocalizationsParityTest {

    @Test
    fun `во всех версиях одинаковый набор ключей`() {
        val russian = valuesIn(ruFile())
        val english = valuesIn(defaultFile())
        val englishExplicit = valuesIn(englishFile())

        assertEquals(english.keys, russian.keys, "Наборы ключей русской и английской версий различаются")
        assertEquals(
            english.keys,
            englishExplicit.keys,
            "Наборы ключей версии по умолчанию и явной английской различаются",
        )
    }

    @Test
    fun `английская версия не содержит русских строк`() {
        val values = valuesIn(defaultFile())
        val cyrillic = values.filter { (_, value) ->
            value.any { char -> char.code in 0x0400..0x04FF }
        }

        assertTrue(cyrillic.isEmpty(), "В английской версии есть кириллица: $cyrillic")
    }

    @Test
    fun `значения строк не пустые`() {
        listOf(defaultFile(), englishFile(), ruFile()).forEach { file ->
            valuesIn(file).forEach { (key, value) ->
                assertTrue(value.isNotBlank(), "Строка $key в ${file.path} пустая")
            }
        }
    }

    /**
     * Возвращает соответствие «ключ — значение».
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

    /** Явная английская версия ресурсов. */
    private fun englishFile(): File = locate("values-en/strings.xml")

    /** Файл русских ресурсов. */
    private fun ruFile(): File = locate("values-ru/strings.xml")

    /**
     * Ищет файл ресурсов, поднимаясь по дереву каталогов.
     *
     * Рабочий каталог теста не зафиксирован Gradle, поэтому путь ищется
     * относительно корня проекта.
     */
    private fun locate(relativePath: String): File {
        var directory: File? = File(".").absoluteFile

        while (directory != null) {
            val direct = File(directory, "src/main/composeResources/$relativePath")
            if (direct.exists()) {
                return direct
            }
            val nested = File(directory, "desktopApp/src/main/composeResources/$relativePath")
            if (nested.exists()) {
                return nested
            }
            directory = directory.parentFile
        }
        error("Файл ресурсов не найден: $relativePath")
    }
}
