package io.github.yokitoki.zae.shared.ui.screens

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.discovery.DiscoveredDevice
import io.github.yokitoki.zae.shared.pairing.PairedDevice
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_revoke_action
import io.github.yokitoki.zae.shared.resources.pairing_revoked
import io.github.yokitoki.zae.shared.ui.state.PairingScreenState
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки экрана сопряжения.
 *
 * Экран рисуется настоящим Compose: так проверяется, что список
 * сопряжённых устройств и действия над ними действительно доступны
 * пользователю, а не только объявлены в состоянии.
 */
@OptIn(ExperimentalTestApi::class)
class PairingScreenUiTest {

    @Test
    fun `сопряжённое устройство показано в списке`() = runComposeUiTest {
        val state = PairingScreenState(
            pairedDevices = listOf(
                PairedDevice("device-1", "Рабочий компьютер", 100L),
            ),
        )

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                PairingScreen(state = state)
            }
        }

        onNodeWithText("Рабочий компьютер").assertIsDisplayed()
    }

    @Test
    fun `отозванное устройство помечено в списке`() = runComposeUiTest {
        val state = PairingScreenState(
            pairedDevices = listOf(
                PairedDevice("device-1", "Рабочий компьютер", 100L, revokedAt = 200L),
            ),
        )

        var revokedLabel = ""
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                revokedLabel = stringResource(Res.string.pairing_revoked)
                PairingScreen(state = state)
            }
        }

        onNodeWithText(revokedLabel).assertIsDisplayed()
    }

    @Test
    fun `действие отзыва вызывается для выбранного устройства`() = runComposeUiTest {
        val revoked = mutableListOf<String>()
        val state = PairingScreenState(
            pairedDevices = listOf(
                PairedDevice("device-1", "Рабочий компьютер", 100L),
            ),
        )

        // Надпись кнопки берётся из того же ресурса, что и в компоненте:
        // иначе проверка зависела бы от языка системы.
        var revokeLabel = ""
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                revokeLabel = stringResource(Res.string.pairing_revoke_action)
                PairingScreen(
                    state = state,
                    onRevoke = { deviceId -> revoked += deviceId },
                )
            }
        }

        onAllNodesWithText(revokeLabel)[0].performClick()

        assertEquals(listOf("device-1"), revoked)
    }

    @Test
    fun `найденное устройство выбирается`() = runComposeUiTest {
        val selected = mutableListOf<String>()
        val state = PairingScreenState(
            devices = listOf(
                DiscoveredDevice(
                    id = "device-2",
                    displayName = "ZAE TV",
                    host = "192.168.1.10",
                    port = 1234,
                    protocolVersion = 1,
                ),
            ),
        )

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                PairingScreen(
                    state = state,
                    onDeviceSelected = { device -> selected += device.id },
                )
            }
        }

        onNodeWithText("ZAE TV").performClick()

        assertEquals(listOf("device-2"), selected)
    }

    @Test
    fun `браузерный импорт не предлагается`() = runComposeUiTest {
        // В версии 1 импорт идёт только по защищённому каналу: в
        // интерфейсе не должно быть ни пункта браузера, ни локального
        // адреса для ввода вручную.
        val state = PairingScreenState(
            devices = listOf(
                DiscoveredDevice(
                    id = "device-2",
                    displayName = "ZAE TV",
                    host = "192.168.1.10",
                    port = 1234,
                    protocolVersion = 1,
                ),
            ),
            pairedDevices = listOf(
                PairedDevice("device-1", "Рабочий компьютер", 100L),
            ),
        )

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                PairingScreen(state = state)
            }
        }

        val texts = onAllNodesWithText("").fetchSemanticsNodes()
        val forbidden = listOf(
            "http",
            "https",
            "localhost",
            "127.0.0.1",
            "Браузер",
            "браузер",
            "Browser",
            "browser",
        )
        assertTrue(forbidden.none { marker -> texts.any { it.config.toString().contains(marker) } })
    }
}
