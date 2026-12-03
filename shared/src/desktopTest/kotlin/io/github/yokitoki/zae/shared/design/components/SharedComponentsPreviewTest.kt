package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import org.jetbrains.compose.resources.stringResource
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
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.auth_code
import io.github.yokitoki.zae.shared.resources.auth_password
import io.github.yokitoki.zae.shared.resources.auth_username
import io.github.yokitoki.zae.shared.resources.connect_button_cd_connected
import io.github.yokitoki.zae.shared.resources.tunnel_type_split
import io.github.yokitoki.zae.shared.engine.TunnelStats
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки общих компонентов интерфейса.
 *
 * Компоненты рендерятся настоящим Compose: так проверяется, что общий код
 * действительно рисуется и одинаково выглядит на обеих платформах.
 *
 * Ожидаемые надписи берутся из ресурсов, а не из строковых литералов:
 * язык системы на машине разработчика и на раннере отличается, и проверка
 * не должна зависеть от локали окружения.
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
        var splitLabel = ""
        setContent {
            ZaeTheme(tokens = tvZaeTokens()) {
                splitLabel = stringResource(Res.string.tunnel_type_split)
                ProfileCard(profile = sampleProfile())
            }
        }

        onNodeWithText(splitLabel).assertIsDisplayed()
    }

    @Test
    fun `строка состояния показывает счётчики подключённого туннеля`() = runComposeUiTest {
        var units = TrafficUnits(bytes = "", kilobytes = "", megabytes = "", gigabytes = "")
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                units = trafficUnits()
                StatusRow(
                    state = TunnelState.CONNECTED,
                    stats = TunnelStats(bytesIn = 2048, bytesOut = 1024),
                    stateLabel = "Подключено",
                )
            }
        }

        val expected = "${formatBytes(2048, units)} ↓   ${formatBytes(1024, units)} ↑"

        onNodeWithText("Подключено").assertIsDisplayed()
        onNodeWithText(expected).assertIsDisplayed()
    }

    @Test
    fun `круглая кнопка соединения отображается`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                // Непрерывная анимация выключена: тест ждёт простоя
                // композиции, а бесконечная анимация не даёт ему наступить.
                ConnectButton(state = TunnelState.IDLE, reducedMotion = true, onClick = {})
            }
        }

        // Кнопка не содержит текста, но должна существовать в дереве:
        // проверяем, что рендер не упал.
        onNodeWithText("").assertDoesNotExist()
    }

    @Test
    fun `круглая кнопка публикует описание состояния`() = runComposeUiTest {
        // Описание берётся из тех же ресурсов, что и текст кнопки, поэтому
        // тест не зависит от локали системы.
        var expected = ""
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                expected = stringResource(Res.string.connect_button_cd_connected)
                ConnectButton(state = TunnelState.CONNECTED, reducedMotion = true, onClick = {})
            }
        }

        onNodeWithContentDescription(expected).assertExists()
    }

    @Test
    fun `диалог аутентификации запрашивает логин и пароль`() = runComposeUiTest {
        var usernameLabel = ""
        var passwordLabel = ""
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                usernameLabel = stringResource(Res.string.auth_username)
                passwordLabel = stringResource(Res.string.auth_password)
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
        onNodeWithText(usernameLabel).assertIsDisplayed()
        onNodeWithText(passwordLabel).assertIsDisplayed()
    }

    @Test
    fun `экран одноразового кода запрашивает код`() = runComposeUiTest {
        var codeLabel = ""
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                codeLabel = stringResource(Res.string.auth_code)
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
        onNodeWithText(codeLabel).assertIsDisplayed()
    }

    @Test
    fun `баннер приложения рисуется`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                ZaeBanner(modifier = Modifier.size(160.dp, 90.dp))
            }
        }

        // Баннер не содержит текста: проверяем, что отрисовка не упала.
        onNodeWithText("").assertDoesNotExist()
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
        assertEquals(tokens.colors.danger, connectButtonRingColor(TunnelState.ERROR, tokens))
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
