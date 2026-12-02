package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * Обработчики сочетаний клавиш macOS.
 *
 * Сочетания работают и с Cmd, и с Ctrl: на macOS это Cmd, на других
 * настольных системах — Ctrl. Действия те же самые, что и у кнопок мышью,
 * поэтому клавиатура и мышь дают один и тот же результат.
 */
data class DesktopShortcuts(
    /** Cmd/Ctrl+Shift+C — подключить или отключить туннель. */
    val onToggleConnection: () -> Unit,
    /** Cmd/Ctrl+Shift+D — отключить все туннели. */
    val onDisconnectAll: () -> Unit,
    /** Cmd/Ctrl+W — скрыть окно, оставив приложение в menu bar. */
    val onHideWindow: () -> Unit,
)

/**
 * Навешивает сочетания клавиш на корневой элемент окна.
 *
 * Обработка выполняется на этапе preview: событие перехватывается до
 * того, как его получит элемент под курсором, поэтому сочетание работает
 * одинаково при любом фокусе — в том числе в поле ввода пароля.
 *
 * @param shortcuts действия сочетаний.
 * @return модификатор с обработчиком клавиш.
 */
fun Modifier.desktopShortcuts(shortcuts: DesktopShortcuts): Modifier =
    onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) {
            return@onPreviewKeyEvent false
        }
        val command = event.isMetaPressed || event.isCtrlPressed
        if (!command) {
            return@onPreviewKeyEvent false
        }
        when {
            event.isShiftPressed && event.key == Key.C -> {
                shortcuts.onToggleConnection()
                true
            }

            event.isShiftPressed && event.key == Key.D -> {
                shortcuts.onDisconnectAll()
                true
            }

            event.key == Key.W -> {
                shortcuts.onHideWindow()
                true
            }

            else -> false
        }
    }
