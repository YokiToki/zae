package io.github.yokitoki.zae.desktop.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * Выбор файла конфигурации в системном диалоге macOS.
 *
 * Диалог AWT создаётся на EDT: компоненты Swing/AWT не потокобезопасны,
 * и системный диалог должен жить в потоке отображения. Сам диалог
 * модальный, поэтому он открывает собственный цикл событий и не
 * замораживает окно приложения — блокируется только корутина, которая
 * его открыла.
 */
object DesktopFilePicker {

    /**
     * Показывает диалог выбора файла конфигурации.
     *
     * @param parent окно-владелец диалога.
     * @param title заголовок диалога.
     * @return выбранный файл либо `null`, если пользователь отказался.
     */
    suspend fun chooseProfileFile(parent: Frame?, title: String): File? =
        withContext(Dispatchers.Swing) {
            val dialog = FileDialog(parent, title, FileDialog.LOAD).apply {
                filenameFilter = java.io.FilenameFilter { _, name ->
                    name.endsWith(".ovpn", ignoreCase = true)
                }
                isMultipleMode = false
                isVisible = true
            }

            val fileName = dialog.file ?: return@withContext null
            val directory = dialog.directory ?: return@withContext null

            File(directory, fileName)
        }
}
