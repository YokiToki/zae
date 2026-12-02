package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.TunnelStats
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.state_authenticating
import io.github.yokitoki.zae.shared.resources.state_connected
import io.github.yokitoki.zae.shared.resources.state_connecting
import io.github.yokitoki.zae.shared.resources.state_disconnecting
import io.github.yokitoki.zae.shared.resources.state_error
import io.github.yokitoki.zae.shared.resources.state_idle
import io.github.yokitoki.zae.shared.resources.unit_bytes
import io.github.yokitoki.zae.shared.resources.unit_gigabytes
import io.github.yokitoki.zae.shared.resources.unit_kilobytes
import io.github.yokitoki.zae.shared.resources.unit_megabytes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Строка состояния туннеля.
 *
 * Показывает признак соединения и доступные счётчики. Компонент общий:
 * и Android TV, и macOS используют один и тот же код.
 *
 * @param state состояние туннеля.
 * @param stats счётчики трафика.
 */
@Composable
fun StatusRow(
    state: TunnelState,
    stats: TunnelStats,
    modifier: Modifier = Modifier,
    stateLabel: String? = null,
) {
    val tokens = zaeTokens()
    val label = stateLabel ?: state.localizedLabel()
    val units = trafficUnits()

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = tokens.spacing.large,
                vertical = tokens.spacing.medium,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        StateIndicator(state)

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )
            if (state == TunnelState.CONNECTED) {
                Text(
                    text = "${formatBytes(stats.bytesIn, units)} ↓   " +
                        "${formatBytes(stats.bytesOut, units)} ↑",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Круглый индикатор состояния.
 */
@Composable
fun StateIndicator(
    state: TunnelState,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()
    val color = state.indicatorColor(tokens.colors.success, tokens.colors.disconnected)

    Column(
        modifier = modifier
            .size(tokens.sizes.touchTargetSize / 2)
            .background(color.copy(alpha = 0.18f), CircleShape),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Column(
            modifier = Modifier
                .size(tokens.sizes.touchTargetSize / 3)
                .background(color, CircleShape),
        ) {}
    }
}

/**
 * Цвет индикатора по состоянию.
 */
private fun TunnelState.indicatorColor(success: Color, disconnected: Color): Color = when (this) {
    TunnelState.CONNECTED -> success
    TunnelState.CONNECTING,
    TunnelState.AUTHENTICATING,
    TunnelState.DISCONNECTING,
    -> disconnected
    TunnelState.IDLE,
    TunnelState.ERROR,
    -> disconnected
}

/**
 * Локализованный текст состояния туннеля.
 *
 * Тексты берутся из общих ресурсов, поэтому русский и английский варианты
 * отличаются без правок платформенного кода.
 */
@Composable
internal fun TunnelState.localizedLabel(): String = stringResource(labelResource())

/**
 * Ресурс с текстом состояния туннеля.
 */
internal fun TunnelState.labelResource(): StringResource = when (this) {
    TunnelState.IDLE -> Res.string.state_idle
    TunnelState.CONNECTING -> Res.string.state_connecting
    TunnelState.AUTHENTICATING -> Res.string.state_authenticating
    TunnelState.CONNECTED -> Res.string.state_connected
    TunnelState.DISCONNECTING -> Res.string.state_disconnecting
    TunnelState.ERROR -> Res.string.state_error
}

/**
 * Единицы объёма трафика.
 *
 * @property bytes байты.
 * @property kilobytes килобайты.
 * @property megabytes мегабайты.
 * @property gigabytes гигабайты.
 */
data class TrafficUnits(
    val bytes: String,
    val kilobytes: String,
    val megabytes: String,
    val gigabytes: String,
)

/**
 * Возвращает единицы объёма трафика для текущего языка.
 */
@Composable
fun trafficUnits(): TrafficUnits = TrafficUnits(
    bytes = stringResource(Res.string.unit_bytes),
    kilobytes = stringResource(Res.string.unit_kilobytes),
    megabytes = stringResource(Res.string.unit_megabytes),
    gigabytes = stringResource(Res.string.unit_gigabytes),
)

/**
 * Форматирует объём трафика.
 *
 * @param bytes объём в байтах.
 * @param units единицы измерения для текущего языка.
 */
fun formatBytes(bytes: Long, units: TrafficUnits): String = when {
    bytes < 1024 -> "$bytes ${units.bytes}"
    bytes < 1024 * 1024 -> "${bytes / 1024} ${units.kilobytes}"
    bytes < 1024L * 1024 * 1024 -> "${bytes / (1024 * 1024)} ${units.megabytes}"
    else -> "${bytes / (1024L * 1024 * 1024)} ${units.gigabytes}"
}
