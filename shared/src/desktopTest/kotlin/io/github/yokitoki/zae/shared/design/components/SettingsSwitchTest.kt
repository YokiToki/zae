package io.github.yokitoki.zae.shared.design.components

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.setting_state_off
import io.github.yokitoki.zae.shared.resources.setting_state_on
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test

/**
 * Проверки переключателя настройки.
 *
 * Состояние показывается текстом «Вкл.»/«Выкл.»: на телевизоре нет
 * указателя мыши, и состояние должно читаться без наведения.
 *
 * Ожидаемые надписи берутся из ресурсов: язык системы на машине
 * разработчика и на раннере отличается.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsSwitchTest {

    @Test
    fun `выключенная настройка показывает подпись о состоянии`() = runComposeUiTest {
        var stateLabel = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                stateLabel = stringResource(Res.string.setting_state_off)
                SettingsSwitch(
                    label = "Kill switch",
                    help = "Block network traffic when the tunnel drops",
                    enabled = false,
                    onToggle = {},
                )
            }
        }

        onNodeWithText("Kill switch").assertIsDisplayed()
        onNodeWithText("Block network traffic when the tunnel drops").assertIsDisplayed()
        onNodeWithText(stateLabel).assertIsDisplayed()
    }

    @Test
    fun `включённая настройка показывает подпись о состоянии`() = runComposeUiTest {
        var stateLabel = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                stateLabel = stringResource(Res.string.setting_state_on)
                SettingsSwitch(
                    label = "Auto-connect",
                    help = "Connect the VPN when the app starts",
                    enabled = true,
                    onToggle = {},
                )
            }
        }

        onNodeWithText(stateLabel).assertIsDisplayed()
    }
}
