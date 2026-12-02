package io.github.yokitoki.zae.shared.resources

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки паритета локализаций.
 *
 * Каждый ключ текста должен присутствовать и в русской, и в английской
 * версии ресурсов: иначе пользователь увидит пустое место или чужой язык.
 */
class LocalizationsParityTest {

    @Test
    fun `русская и английская версии содержат одинаковые ключи`() {
        val russian = keysIn(ruFile())
        val english = keysIn(defaultFile())
        val englishExplicit = keysIn(englishFile())

        assertEquals(
            emptySet(),
            russian - english,
            "В английской версии не хватает ключей",
        )
        assertEquals(
            emptySet(),
            english - russian,
            "В русской версии не хватает ключей",
        )
        assertEquals(
            emptySet(),
            englishExplicit - russian,
            "В явной английской версии не хватает ключей",
        )
        assertEquals(
            emptySet(),
            russian - englishExplicit,
            "В явной английской версии есть лишние ключи",
        )
    }

    @Test
    fun `в русской версии есть ключи`() {
        assertTrue(keysIn(ruFile()).isNotEmpty())
    }

    @Test
    fun `английская версия не содержит русских строк`() {
        // Английская версия — значения по умолчанию: она показывается
        // пользователю, выбравшему английский язык.
        val values = valuesIn(defaultFile())
        val cyrillic = values.values.filter { value ->
            value.any { char -> char.code in 0x0400..0x04FF }
        }

        assertTrue(cyrillic.isEmpty(), "В английской версии есть кириллица: $cyrillic")
    }

    @Test
    fun `русская версия переводит ключи интерфейса`() {
        val russian = valuesIn(ruFile())
        val english = valuesIn(defaultFile())

        assertEquals(english.keys, russian.keys)
    }

    @Test
    fun `файлы ресурсов находятся`() {
        assertTrue(defaultFile().exists())
        assertTrue(englishFile().exists())
        assertTrue(ruFile().exists())
    }

    /**
     * Возвращает множество ключей ресурсов.
     */
    private fun keysIn(file: File): Set<String> = valuesIn(file).keys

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
            val direct = File(directory, "src/commonMain/composeResources/$relativePath")
            if (direct.exists()) {
                return direct
            }
            val nested = File(directory, "shared/src/commonMain/composeResources/$relativePath")
            if (nested.exists()) {
                return nested
            }
            directory = directory.parentFile
        }
        error("Файл ресурсов не найден: $relativePath")
    }
}
