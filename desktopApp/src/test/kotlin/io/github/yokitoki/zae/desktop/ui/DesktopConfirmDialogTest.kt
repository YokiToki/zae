package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки модального окна подтверждения на macOS.
 *
 * Удаление конфигурации необратимо, поэтому окно обязано показывать
 * вопрос, сам текст и действие подтверждения — и ничего не удалять, пока
 * пользователь не подтвердил.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopConfirmDialogTest {

    @Test
    fun `окно показывает вопрос и действие подтверждения`() = runComposeUiTest {
        var confirmed = false

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopConfirmDialog(
                    title = "Удалить конфигурацию?",
                    text = "Конфигурация «work-server» будет удалена.",
                    confirmLabel = "Удалить",
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                )
            }
        }

        onNodeWithText("Удалить конфигурацию?").assertIsDisplayed()
        onNodeWithText("Конфигурация «work-server» будет удалена.").assertIsDisplayed()
        onNodeWithText("Удалить").assertIsDisplayed()
        onNodeWithText("Отмена").assertIsDisplayed()
    }

    @Test
    fun `подтверждение вызывает действие`() = runComposeUiTest {
        var confirmed = false

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopConfirmDialog(
                    title = "Удалить конфигурацию?",
                    text = "Конфигурация «work-server» будет удалена.",
                    confirmLabel = "Удалить",
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                )
            }
        }

        onNodeWithText("Удалить").performClick()

        assertTrue(confirmed)
    }

    @Test
    fun `отмена не вызывает подтверждение`() = runComposeUiTest {
        var confirmed = false
        var dismissed = false

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopConfirmDialog(
                    title = "Удалить конфигурацию?",
                    text = "Конфигурация «work-server» будет удалена.",
                    confirmLabel = "Удалить",
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        onNodeWithText("Отмена").performClick()

        assertEquals(false, confirmed)
        assertTrue(dismissed)
    }
}
