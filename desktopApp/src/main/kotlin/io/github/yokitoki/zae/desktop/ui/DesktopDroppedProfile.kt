package io.github.yokitoki.zae.desktop.ui

import java.io.File
import java.net.URI

/**
 * Разбор перетаскивания файла конфигурации в окно.
 *
 * Разбор вынесен отдельно от обработчика события: правило «берётся
 * первый файл, посторонний объект игнорируется» должно проверяться
 * обычным модульным тестом, без окна.
 */
object DesktopDroppedProfile {

    /**
     * Первый перетащенный файл конфигурации.
     *
     * @param uris адреса перетащенных объектов в формате URI.
     * @return файл конфигурации либо `null`, если среди объектов нет
     *   файла.
     */
    fun firstFile(uris: List<String>): File? =
        uris.asSequence()
            .mapNotNull { uri -> runCatching { File(URI(uri)) }.getOrNull() }
            .firstOrNull { it.isFile }
}
