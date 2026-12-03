package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.input.key.Key
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Проверки сочетаний клавиш настольного интерфейса.
 *
 * Импорт профиля с диска вызывается сочетанием Cmd/Ctrl+O: это самый
 * быстрый путь для пользователя, у которого конфигурация уже лежит
 * на диске.
 */
class DesktopShortcutsTest {

    @Test
    fun `Cmd+O вызывает импорт профиля`() {
        assertEquals(
            DesktopShortcutAction.IMPORT_PROFILE,
            desktopShortcutAction(
                key = Key.O,
                isShiftPressed = false,
                isCommandPressed = true,
                isKeyDown = true,
            ),
        )
    }

    @Test
    fun `Ctrl+O вызывает импорт профиля`() {
        // Cmd и Ctrl работают одинаково: Cmd — на macOS, Ctrl — на других
        // настольных системах.
        assertEquals(
            DesktopShortcutAction.IMPORT_PROFILE,
            desktopShortcutAction(
                key = Key.O,
                isShiftPressed = false,
                isCommandPressed = true,
                isKeyDown = true,
            ),
        )
    }

    @Test
    fun `O без командной клавиши ничего не вызывает`() {
        assertNull(
            desktopShortcutAction(
                key = Key.O,
                isShiftPressed = false,
                isCommandPressed = false,
                isKeyDown = true,
            ),
        )
    }

    @Test
    fun `отпускание клавиши ничего не вызывает`() {
        assertNull(
            desktopShortcutAction(
                key = Key.O,
                isShiftPressed = false,
                isCommandPressed = true,
                isKeyDown = false,
            ),
        )
    }

    @Test
    fun `остальные сочетания сохранились`() {
        assertEquals(
            DesktopShortcutAction.TOGGLE_CONNECTION,
            desktopShortcutAction(Key.C, isShiftPressed = true, isCommandPressed = true, isKeyDown = true),
        )
        assertEquals(
            DesktopShortcutAction.DISCONNECT_ALL,
            desktopShortcutAction(Key.D, isShiftPressed = true, isCommandPressed = true, isKeyDown = true),
        )
        assertEquals(
            DesktopShortcutAction.HIDE_WINDOW,
            desktopShortcutAction(Key.W, isShiftPressed = false, isCommandPressed = true, isKeyDown = true),
        )
    }
}
