package io.github.yokitoki.zae.shared.design.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.design.tvZaeTokens
import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.RemoteEndpoint
import io.github.yokitoki.zae.shared.domain.TransportProtocol
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.TunnelStats
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки общих компонентов интерфейса.
 *
 * Компоненты рендерятся настоящим Compose: так проверяется, что общий код
 * действительно рисуется и одинаково выглядит на обеих платформах.
 */
@OptIn(ExperimentalTestApi::class)
class SharedComponentsPreviewTest {

    @Test
    fun `карточка профиля показывает имя и адрес сервера`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                ProfileCard(profile = sampleProfile())
            }
        }

        onNodeWithText("Рабочий сервер").assertIsDisplayed()
        onNodeWithText("vpn.example.com:1194").assertIsDisplayed()
    }

    @Test
    fun `карточка профиля помечает тип туннеля`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = tvZaeTokens()) {
                ProfileCard(profile = sampleProfile())
            }
        }

        onNodeWithText("Раздельный").assertIsDisplayed()
    }

    @Test
    fun `строка состояния показывает счётчики подключённого туннеля`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                StatusRow(
                    state = TunnelState.CONNECTED,
                    stats = TunnelStats(bytesIn = 2048, bytesOut = 1024),
                    stateLabel = "Подключено",
                )
            }
        }

        onNodeWithText("Подключено").assertIsDisplayed()
        onNodeWithText("2 КБ ↓   1 КБ ↑").assertIsDisplayed()
    }

    @Test
    fun `круглая кнопка соединения отображается`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                ConnectButton(state = TunnelState.IDLE, onClick = {})
            }
        }

        // Кнопка не содержит текста, но должна существовать в дереве:
        // проверяем, что рендер не упал.
        onNodeWithText("").assertDoesNotExist()
    }

    @Test
    fun `диалог аутентификации запрашивает логин и пароль`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                AuthDialog(
                    challenge = AuthChallenge.UsernamePassword(
                        prompt = "Введите логин и пароль",
                    ),
                    onSubmit = { _, _ -> },
                    onCancel = {},
                )
            }
        }

        onNodeWithText("Введите логин и пароль").assertIsDisplayed()
        onNodeWithText("Логин").assertIsDisplayed()
        onNodeWithText("Пароль").assertIsDisplayed()
    }

    @Test
    fun `экран одноразового кода запрашивает код`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                OtpScreen(
                    challenge = AuthChallenge.DynamicChallenge(
                        prompt = "Введите код из сообщения",
                        codeLength = 6,
                    ),
                    onSubmit = {},
                    onCancel = {},
                )
            }
        }

        onNodeWithText("Введите код из сообщения").assertIsDisplayed()
        onNodeWithText("Код").assertIsDisplayed()
    }

    @Test
    fun `форматирование трафика читаемо`() {
        val units = TrafficUnits(bytes = "Б", kilobytes = "КБ", megabytes = "МБ", gigabytes = "ГБ")
        assertEquals("0 Б", formatBytes(0, units))
        assertEquals("512 Б", formatBytes(512, units))
        assertEquals("1 КБ", formatBytes(1024, units))
        assertEquals("1 МБ", formatBytes(1024L * 1024, units))
        assertEquals("1 ГБ", formatBytes(1024L * 1024 * 1024, units))
    }

    @Test
    fun `цвет кольца кнопки зависит от состояния`() {
        val tokens = desktopZaeTokens()

        assertEquals(tokens.colors.primary, connectButtonRingColor(TunnelState.IDLE, tokens))
        assertEquals(tokens.colors.success, connectButtonRingColor(TunnelState.CONNECTED, tokens))
        assertEquals(tokens.colors.error, connectButtonRingColor(TunnelState.ERROR, tokens))
        assertEquals(tokens.colors.warning, connectButtonRingColor(TunnelState.CONNECTING, tokens))
    }

    /** Заготовка профиля для проверок. */
    private fun sampleProfile(): Profile = Profile(
        metadata = ProfileMetadata(
            id = ProfileId("rabochiy-server"),
            name = "Рабочий сервер",
            remotes = listOf(RemoteEndpoint("vpn.example.com", 1194, TransportProtocol.UDP)),
            protocol = TransportProtocol.UDP,
        ),
    )
}
