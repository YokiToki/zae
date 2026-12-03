package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * Импорт профиля с диска на macOS.
 *
 * Контроллер читает файл и объясняет причину отказа, а допустимость
 * конфигурации решает общий конвейер импорта: настольный слой не решает,
 * что можно запускать.
 *
 * Отдельно от ошибок подключения: отказ импорта не связан с туннелем,
 * и его причина живёт здесь, а не в состоянии соединения.
 *
 * @param scope область корутин приложения.
 */
class DesktopImportController(
    private val scope: CoroutineScope,
) {

    private val _error = MutableStateFlow<OvpnFileReadFailure?>(null)

    /** Причина последнего отказа импорта с диска. */
    val error: StateFlow<OvpnFileReadFailure?> = _error.asStateFlow()

    /**
     * Читает файл и передаёт его содержимое в конвейер импорта.
     *
     * Файл читается вне UI-потока. Прежняя причина отказа снимается,
     * как только файл прочитан: она больше не описывает текущее
     * состояние, а новую ошибку, если она будет, сообщит конвейер.
     *
     * @param file файл конфигурации либо `null`, если пользователь закрыл
     *   диалог.
     * @param onReady вызывается с именем профиля и содержимым файла, если
     *   файл прочитан.
     */
    fun import(file: File?, onReady: (suggestedName: String, content: String) -> Unit) {
        scope.launch {
            when (val prepared = DesktopProfileImporter.prepare(file)) {
                is DesktopImportResult.Ready -> {
                    _error.value = null
                    onReady(prepared.suggestedName, prepared.content)
                }

                is DesktopImportResult.Rejected ->
                    _error.value = prepared.reason

                // Файл не выбран: пользователь закрыл диалог, состояние
                // профилей не меняется.
                null -> Unit
            }
        }
    }

    /**
     * Сбрасывает сообщение об отказе импорта.
     */
    fun clearError() {
        _error.value = null
    }
}
