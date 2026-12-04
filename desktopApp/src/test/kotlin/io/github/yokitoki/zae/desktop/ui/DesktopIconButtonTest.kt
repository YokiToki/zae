package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.design.components.ZaeIcons
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки кнопки со значком на macOS.
 *
 * Знак без подписи на macOS непонятен: рядом с ним может быть несколько
 * похожих значков. Поэтому над знаком показывается подсказка с названием
 * действия.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopIconButtonTest {

    @Test
    fun `подсказка показывает название действия`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopIconButton(
                    icon = ZaeIcons.SETTINGS,
                    label = "Настройки",
                    onClick = {},
                )
            }
        }

        onNodeWithContentDescription("Настройки").performMouseInput { enter() }
        waitForIdle()

        onNodeWithText("Настройки").assertIsDisplayed()
    }

    @Test
    fun `нажатие вызывает обработчик`() = runComposeUiTest {
        var clicks = 0

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopIconButton(
                    icon = ZaeIcons.SETTINGS,
                    label = "Настройки",
                    onClick = { clicks++ },
                )
            }
        }

        onNodeWithContentDescription("Настройки").performClick()

        assertEquals(1, clicks)
    }
}
