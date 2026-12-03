package io.github.yokitoki.zae.shared.design.components

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.home_action_cancel
import io.github.yokitoki.zae.shared.resources.home_action_connect
import io.github.yokitoki.zae.shared.resources.home_action_disconnect
import io.github.yokitoki.zae.shared.resources.home_vpn_connected
import io.github.yokitoki.zae.shared.resources.home_vpn_disconnected
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test

/**
 * Проверки строки подключения.
 *
 * Строка собирает состояние, имя профиля, время соединения и действия —
 * это то, что пользователь видит, не открывая диагностику.
 */
@OptIn(ExperimentalTestApi::class)
class ConnectionRowPreviewTest {

    @Test
    fun `строка показывает имя профиля и состояние`() = runComposeUiTest {
        var status = ""
        var action = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                status = stringResource(Res.string.home_vpn_disconnected)
                action = stringResource(Res.string.home_action_connect)
                ConnectionRow(
                    state = TunnelState.IDLE,
                    profileName = "Work server",
                    connectedSeconds = 0,
                    onAction = {},
                )
            }
        }

        onNodeWithText("Work server").assertIsDisplayed()
        onNodeWithText(status).assertIsDisplayed()
        onNodeWithText(action).assertIsDisplayed()
    }

    @Test
    fun `строка показывает время соединения`() = runComposeUiTest {
        var status = ""
        var action = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                status = stringResource(Res.string.home_vpn_connected)
                action = stringResource(Res.string.home_action_disconnect)
                ConnectionRow(
                    state = TunnelState.CONNECTED,
                    profileName = "Work server",
                    connectedSeconds = 65,
                    onAction = {},
                )
            }
        }

        onNodeWithText("01:05").assertIsDisplayed()
        onNodeWithText(status).assertIsDisplayed()
        onNodeWithText(action).assertIsDisplayed()
    }

    @Test
    fun `при подключении действие отменяет соединение`() = runComposeUiTest {
        var action = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                action = stringResource(Res.string.home_action_cancel)
                ConnectionRow(
                    state = TunnelState.CONNECTING,
                    profileName = "Work server",
                    connectedSeconds = 0,
                    onAction = {},
                )
            }
        }

        onNodeWithText(action).assertIsDisplayed()
    }
}
