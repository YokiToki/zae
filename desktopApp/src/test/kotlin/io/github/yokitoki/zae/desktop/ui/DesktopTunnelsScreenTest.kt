package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelSession
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.icon_description_back
import io.github.yokitoki.zae.shared.resources.icon_description_disconnect
import io.github.yokitoki.zae.shared.resources.icon_description_disconnect_all
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки экрана активных туннелей на macOS.
 *
 * Экран вынесен из главного: пока туннель один, список на главном экране
 * только занимает место, а на macOS туннелей может быть два — полный и
 * раздельный работают одновременно.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopTunnelsScreenTest {

    @Test
    fun `экран показывает активные туннели`() = runComposeUiTest {
        lateinit var profileName: String

        setContent {
            profileName = "office"
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopTunnelsScreen(
                    sessions = listOf(session()),
                    profiles = listOf(profile()),
                    activeSessionId = SessionId("session-1"),
                    onSelectSession = {},
                    onDisconnect = {},
                    onDisconnectAll = {},
                    onBack = {},
                )
            }
        }

        onNodeWithText(profileName).assertIsDisplayed()
    }

    @Test
    fun `отключение туннеля вызывает обработчик`() = runComposeUiTest {
        var disconnected: SessionId? = null
        lateinit var label: String

        setContent {
            label = stringResource(Res.string.icon_description_disconnect)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopTunnelsScreen(
                    sessions = listOf(session()),
                    profiles = listOf(profile()),
                    activeSessionId = SessionId("session-1"),
                    onSelectSession = {},
                    onDisconnect = { disconnected = it },
                    onDisconnectAll = {},
                    onBack = {},
                )
            }
        }

        onNodeWithContentDescription(label).performClick()

        assertEquals(SessionId("session-1"), disconnected)
    }

    @Test
    fun `возврат на экран подключений вызывает обработчик`() = runComposeUiTest {
        var returned = 0
        lateinit var label: String

        setContent {
            label = stringResource(Res.string.icon_description_back)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopTunnelsScreen(
                    sessions = listOf(session()),
                    profiles = listOf(profile()),
                    activeSessionId = SessionId("session-1"),
                    onSelectSession = {},
                    onDisconnect = {},
                    onDisconnectAll = {},
                    onBack = { returned++ },
                )
            }
        }

        onNodeWithContentDescription(label).performClick()

        assertEquals(1, returned)
    }

    @Test
    fun `отключение всех туннелей вызывает обработчик`() = runComposeUiTest {
        var disconnectedAll = 0
        lateinit var label: String

        setContent {
            label = stringResource(Res.string.icon_description_disconnect_all)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopTunnelsScreen(
                    sessions = listOf(session()),
                    profiles = listOf(profile()),
                    activeSessionId = SessionId("session-1"),
                    onSelectSession = {},
                    onDisconnect = {},
                    onDisconnectAll = { disconnectedAll++ },
                    onBack = {},
                )
            }
        }

        onNodeWithContentDescription(label).performClick()

        assertEquals(1, disconnectedAll)
    }

    /**
     * Тестовая сессия туннеля.
     */
    private fun session(): TunnelSession = TunnelSession(
        id = SessionId("session-1"),
        profileId = ProfileId("profile-1"),
        state = TunnelState.CONNECTED,
    )

    /**
     * Тестовый профиль.
     */
    private fun profile(): Profile = Profile(
        metadata = ProfileMetadata(
            id = ProfileId("profile-1"),
            name = "office",
        ),
    )
}
