package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadFailure
import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadResult
import io.github.yokitoki.zae.shared.ovpn.OvpnFileReader
import java.io.File

/**
 * Результат попытки импортировать файл конфигурации с диска.
 *
 * Отдельный тип нужен потому, что чтение файла и его проверка — разные
 * вещи: файл может оказаться слишком большим или оказаться не тем
 * расширением ещё до того, как содержимое попадёт в конвейер импорта.
 */
sealed interface DesktopImportResult {

    /** Файл прочитан и может быть передан конвейеру импорта. */
    data class Ready(val suggestedName: String, val content: String) : DesktopImportResult

    /** Импорт невозможен: указана причина. */
    data class Rejected(val reason: OvpnFileReadFailure) : DesktopImportResult
}

/**
 * Чтение файла конфигурации для импорта.
 *
 * Обёртка над общим [OvpnFileReader]: настольное приложение должно
 * показать пользователю причину отказа, а не молча ничего не сделать.
 */
object DesktopProfileImporter {

    /**
     * Читает файл и готовит его к импорту.
     *
     * @param file файл конфигурации либо `null`, если пользователь
     *   отказался от выбора файла.
     * @return содержимое файла, причина отказа или `null`, если файл не
     *   выбран.
     */
    fun prepare(file: File?): DesktopImportResult? {
        if (file == null) {
            return null
        }
        return prepareFile(file)
    }

    /**
     * Читает выбранный файл конфигурации.
     *
     * @param file файл конфигурации.
     * @return содержимое файла или причина отказа.
     */
    private fun prepareFile(file: File): DesktopImportResult =
        when (val result = OvpnFileReader.read(file)) {
            is OvpnFileReadResult.Success -> DesktopImportResult.Ready(
                suggestedName = OvpnFileReader.suggestedName(file),
                content = result.content,
            )

            is OvpnFileReadResult.Failure -> DesktopImportResult.Rejected(result.reason)
        }
}
