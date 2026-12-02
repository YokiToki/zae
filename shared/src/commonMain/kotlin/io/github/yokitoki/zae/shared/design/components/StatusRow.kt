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
    stateLabel: String = state.defaultLabel(),
) {
    val tokens = zaeTokens()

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
                text = stateLabel,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )
            if (state == TunnelState.CONNECTED) {
                Text(
                    text = "${formatBytes(stats.bytesIn)} ↓   ${formatBytes(stats.bytesOut)} ↑",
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
 * Текст состояния по умолчанию.
 *
 * Общие компоненты показывают нейтральный текст; платформенные экраны
 * подставляют локализованный через `composeResources`.
 */
internal fun TunnelState.defaultLabel(): String = when (this) {
    TunnelState.IDLE -> "Отключено"
    TunnelState.CONNECTING -> "Подключение"
    TunnelState.AUTHENTICATING -> "Ожидание ввода"
    TunnelState.CONNECTED -> "Подключено"
    TunnelState.DISCONNECTING -> "Отключение"
    TunnelState.ERROR -> "Ошибка"
}

/**
 * Форматирует объём трафика.
 */
fun formatBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> "${bytes / 1024} КБ"
    bytes < 1024L * 1024 * 1024 -> "${bytes / (1024 * 1024)} МБ"
    else -> "${bytes / (1024L * 1024 * 1024)} ГБ"
}
