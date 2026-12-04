package io.github.yokitoki.zae.desktop.ui

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверка иконки приложения macOS.
 *
 * Иконка лежит в репозитории готовым файлом: она собирается из исходного
 * вектора скриптом `tools/make-app-icon.sh`, и машина сборки не обязана
 * иметь средства рисования. Поэтому проверяется сам файл: он должен быть
 * настоящим `.icns` и содержать все размеры, которые macOS ожидает.
 *
 * Без такой проверки сломанная иконка молча уехала бы в релиз: сборка
 * пакета проходит, а в Dock пользователь видит пустое место.
 */
class DesktopAppIconTest {

    @Test
    fun `иконка приложения содержит все размеры`() {
        val file = locateIcon()

        val bytes = Files.readAllBytes(file.toPath())
        assertTrue(bytes.size > 8, "Файл иконки слишком мал: ${bytes.size} байт")
        assertEquals("icns", String(bytes, 0, 4), "Файл иконки не начинается с сигнатуры icns")

        val buffer = ByteBuffer.wrap(bytes)
        val declaredLength = buffer.getInt(4)
        assertEquals(
            bytes.size,
            declaredLength,
            "Длина файла не совпадает с объявленной в заголовке",
        )

        // Типы иконок macOS: ic04 — 16×16, ic05 — 32×32, ic07 — 128×128,
        // ic08 — 256×256, ic09 — 512×512, ic10 — 1024×1024.
        val types = readTypes(bytes)
        listOf("ic04", "ic05", "ic07", "ic08", "ic09", "ic10").forEach { type ->
            assertTrue(type in types, "В иконке нет типа $type: ${types.sorted()}")
        }
    }

    /**
     * Возвращает типы изображений, записанных в файле `.icns`.
     */
    private fun readTypes(bytes: ByteArray): Set<String> {
        val buffer = ByteBuffer.wrap(bytes)
        val result = mutableSetOf<String>()

        var offset = 8
        while (offset + 8 <= bytes.size) {
            val type = String(bytes, offset, 4, Charsets.US_ASCII)
            val size = buffer.getInt(offset + 4)
            if (size <= 0 || offset + size > bytes.size) {
                break
            }
            result += type
            offset += size
        }
        return result
    }

    /**
     * Ищет файл иконки, поднимаясь по дереву каталогов.
     *
     * Рабочий каталог теста не зафиксирован Gradle, поэтому путь ищется
     * относительно корня проекта.
     */
    private fun locateIcon(): File {
        var directory: File? = File(".").absoluteFile

        while (directory != null) {
            val candidate = File(directory, "desktopApp/icons/zae.icns")
            if (candidate.exists()) {
                return candidate
            }
            directory = directory.parentFile
        }
        error("Файл иконки не найден")
    }
}
