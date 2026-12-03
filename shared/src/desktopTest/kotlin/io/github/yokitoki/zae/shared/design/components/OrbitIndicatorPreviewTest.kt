package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.design.tvZaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки орбитального индикатора.
 *
 * Индикатор рисуется на холсте, поэтому проверяется не текст, а то, что
 * он действительно рисуется в каждом состоянии и не падает: состояния
 * различаются дугами, спутником и знаком в центре.
 */
@OptIn(ExperimentalTestApi::class)
class OrbitIndicatorPreviewTest {

    @Test
    fun `индикатор рисуется в каждом состоянии туннеля`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = tvZaeTokens()) {
                Column {
                    OrbitIndicator(
                        state = TunnelState.IDLE,
                        modifier = Modifier.size(120.dp),
                        showCenter = true,
                    )
                    OrbitIndicator(
                        state = TunnelState.CONNECTING,
                        modifier = Modifier.size(120.dp),
                        showCenter = true,
                    )
                    OrbitIndicator(
                        state = TunnelState.CONNECTED,
                        modifier = Modifier.size(120.dp),
                        showCenter = true,
                    )
                    OrbitIndicator(
                        state = TunnelState.ERROR,
                        modifier = Modifier.size(120.dp),
                        showCenter = true,
                    )
                }
            }
        }

    }

    @Test
    fun `индикатор рисуется без центрального знака`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                OrbitIndicator(
                    state = TunnelState.CONNECTED,
                    modifier = Modifier.size(64.dp),
                    showCenter = false,
                )
            }
        }

    }

    @Test
    fun `состояние индикатора соответствует состоянию туннеля`() {
        assertEquals(OrbitPhase.IDLE, TunnelState.IDLE.toOrbitPhase())
        assertEquals(OrbitPhase.CONNECTING, TunnelState.CONNECTING.toOrbitPhase())
        assertEquals(OrbitPhase.CONNECTING, TunnelState.AUTHENTICATING.toOrbitPhase())
        assertEquals(OrbitPhase.CONNECTED, TunnelState.CONNECTED.toOrbitPhase())
        assertEquals(OrbitPhase.ERROR, TunnelState.ERROR.toOrbitPhase())
    }

    @Test
    fun `путь щита состоит из команд контура`() {
        val commands = ZaeShieldPath.SHIELD.trim()
        assertTrue(commands.startsWith("M"), "щит должен начинаться сmoveto")
        assertTrue(commands.contains("Z"), "щит должен быть замкнутым")
    }
}
