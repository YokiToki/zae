package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.import_profile_action
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки панели действий окна macOS.
 *
 * Импорт профиля с диска должен быть виден в панели: на macOS это
 * основной способ получить конфигурацию, лежащую на диске.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopToolbarTest {

    @Test
    fun `действие импорта профиля видно в панели`() = runComposeUiTest {
        lateinit var label: String
        setContent {
            label = stringResource(Res.string.import_profile_action)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopToolbar(
                    hasTunnel = false,
                    onToggleConnection = {},
                    onDisconnectAll = {},
                    onRefresh = {},
                    onOpenPairing = {},
                    onOpenImport = {},
                    onHideWindow = {},
                    onQuit = {},
                )
            }
        }

        onNodeWithText(label).assertIsDisplayed()
    }

    @Test
    fun `действие импорта вызывает обработчик`() = runComposeUiTest {
        var imported = 0
        lateinit var label: String
        setContent {
            label = stringResource(Res.string.import_profile_action)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopToolbar(
                    hasTunnel = false,
                    onToggleConnection = {},
                    onDisconnectAll = {},
                    onRefresh = {},
                    onOpenPairing = {},
                    onOpenImport = { imported++ },
                    onHideWindow = {},
                    onQuit = {},
                )
            }
        }

        onNodeWithText(label).performClick()

        assertEquals(1, imported)
    }
}
