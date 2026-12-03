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
 * Действие, вызываемое сочетанием клавиш.
 */
enum class DesktopShortcutAction {
    /** Подключить или отключить туннель. */
    TOGGLE_CONNECTION,

    /** Отключить все туннели. */
    DISCONNECT_ALL,

    /** Скрыть окно. */
    HIDE_WINDOW,

    /** Открыть диалог импорта профиля с диска. */
    IMPORT_PROFILE,
}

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
    /** Cmd/Ctrl+O — открыть диалог импорта профиля с диска. */
    val onImportProfile: () -> Unit,
)

/**
 * Определяет действие по событию клавиши.
 *
 * Проверка вынесена отдельно от модификатора: правило сочетания должно
 * проверяться обычным модульным тестом, без окна.
 *
 * @param event событие клавиши.
 * @return действие или `null`, если сочетание не задано.
 */
fun desktopShortcutAction(event: KeyEvent): DesktopShortcutAction? =
    desktopShortcutAction(
        key = event.key,
        isShiftPressed = event.isShiftPressed,
        isCommandPressed = event.isMetaPressed || event.isCtrlPressed,
        isKeyDown = event.type == KeyEventType.KeyDown,
    )

/**
 * Определяет действие по нажатой клавише и модификаторам.
 *
 * @param key нажатая клавиша.
 * @param isShiftPressed нажат ли Shift.
 * @param isCommandPressed нажат ли Cmd или Ctrl.
 * @param isKeyDown нажатие или отпускание.
 * @return действие или `null`, если сочетание не задано.
 */
fun desktopShortcutAction(
    key: Key,
    isShiftPressed: Boolean,
    isCommandPressed: Boolean,
    isKeyDown: Boolean,
): DesktopShortcutAction? {
    if (!isKeyDown) {
        return null
    }
    if (!isCommandPressed) {
        return null
    }
    return when {
        isShiftPressed && key == Key.C -> DesktopShortcutAction.TOGGLE_CONNECTION
        isShiftPressed && key == Key.D -> DesktopShortcutAction.DISCONNECT_ALL
        key == Key.W -> DesktopShortcutAction.HIDE_WINDOW
        key == Key.O -> DesktopShortcutAction.IMPORT_PROFILE
        else -> null
    }
}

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
        when (desktopShortcutAction(event)) {
            DesktopShortcutAction.TOGGLE_CONNECTION -> {
                shortcuts.onToggleConnection()
                true
            }

            DesktopShortcutAction.DISCONNECT_ALL -> {
                shortcuts.onDisconnectAll()
                true
            }

            DesktopShortcutAction.HIDE_WINDOW -> {
                shortcuts.onHideWindow()
                true
            }

            DesktopShortcutAction.IMPORT_PROFILE -> {
                shortcuts.onImportProfile()
                true
            }

            null -> false
        }
    }
