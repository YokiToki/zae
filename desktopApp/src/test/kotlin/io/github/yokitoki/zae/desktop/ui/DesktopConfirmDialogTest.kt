package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.delete_confirm_action
import io.github.yokitoki.zae.shared.resources.delete_confirm_text
import io.github.yokitoki.zae.shared.resources.delete_confirm_title
import io.github.yokitoki.zae.shared.resources.dialog_cancel_action
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки модального окна подтверждения на macOS.
 *
 * Удаление конфигурации необратимо, поэтому окно обязано показывать
 * вопрос, сам текст и действие подтверждения — и ничего не удалять, пока
 * пользователь не подтвердил.
 *
 * Ожидаемые надписи берутся из ресурсов: язык системы на машине
 * разработчика и на раннере отличается.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopConfirmDialogTest {

    @Test
    fun `окно показывает вопрос и действие подтверждения`() = runComposeUiTest {
        var confirmed = false
        lateinit var title: String
        lateinit var text: String
        lateinit var confirmLabel: String
        lateinit var cancelLabel: String

        setContent {
            title = stringResource(Res.string.delete_confirm_title)
            text = stringResource(Res.string.delete_confirm_text, "work-server")
            confirmLabel = stringResource(Res.string.delete_confirm_action)
            cancelLabel = stringResource(Res.string.dialog_cancel_action)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopConfirmDialog(
                    title = title,
                    text = text,
                    confirmLabel = confirmLabel,
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                )
            }
        }

        onNodeWithText(title).assertIsDisplayed()
        onNodeWithText(text).assertIsDisplayed()
        onNodeWithText(confirmLabel).assertIsDisplayed()
        onNodeWithText(cancelLabel).assertIsDisplayed()
    }

    @Test
    fun `подтверждение вызывает действие`() = runComposeUiTest {
        var confirmed = false
        lateinit var confirmLabel: String

        setContent {
            confirmLabel = stringResource(Res.string.delete_confirm_action)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopConfirmDialog(
                    title = stringResource(Res.string.delete_confirm_title),
                    text = stringResource(Res.string.delete_confirm_text, "work-server"),
                    confirmLabel = confirmLabel,
                    onConfirm = { confirmed = true },
                    onDismiss = {},
                )
            }
        }

        onNodeWithText(confirmLabel).performClick()

        assertTrue(confirmed)
    }

    @Test
    fun `отмена не вызывает подтверждение`() = runComposeUiTest {
        var confirmed = false
        var dismissed = false
        lateinit var cancelLabel: String

        setContent {
            cancelLabel = stringResource(Res.string.dialog_cancel_action)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopConfirmDialog(
                    title = stringResource(Res.string.delete_confirm_title),
                    text = stringResource(Res.string.delete_confirm_text, "work-server"),
                    confirmLabel = stringResource(Res.string.delete_confirm_action),
                    onConfirm = { confirmed = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        onNodeWithText(cancelLabel).performClick()

        assertEquals(false, confirmed)
        assertTrue(dismissed)
    }
}
