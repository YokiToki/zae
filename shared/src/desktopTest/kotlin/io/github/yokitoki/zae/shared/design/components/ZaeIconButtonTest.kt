package io.github.yokitoki.zae.shared.design.components

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки общей кнопки-иконки.
 *
 * Кнопка показывает только знак, поэтому единственный способ узнать, что
 * она делает, — описание для программ экранного доступа. Оно и
 * проверяется: без него кнопка на экране телевизора и в шапке окна
 * непонятна.
 */
@OptIn(ExperimentalTestApi::class)
class ZaeIconButtonTest {

    @Test
    fun `кнопка описана для программ экранного доступа`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                ZaeIconButton(
                    icon = ZaeIcons.SETTINGS,
                    label = "Настройки",
                    onClick = {},
                )
            }
        }

        onNodeWithContentDescription("Настройки").assertIsDisplayed()
    }

    @Test
    fun `нажатие вызывает обработчик`() = runComposeUiTest {
        var clicks = 0

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                ZaeIconButton(
                    icon = ZaeIcons.SETTINGS,
                    label = "Настройки",
                    onClick = { clicks++ },
                )
            }
        }

        onNodeWithContentDescription("Настройки").performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun `неактивная кнопка не вызывает обработчик`() = runComposeUiTest {
        var clicks = 0

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                ZaeIconButton(
                    icon = ZaeIcons.SETTINGS,
                    label = "Настройки",
                    onClick = { clicks++ },
                    enabled = false,
                )
            }
        }

        onNodeWithContentDescription("Настройки").performClick()

        assertEquals(0, clicks)
    }
}
