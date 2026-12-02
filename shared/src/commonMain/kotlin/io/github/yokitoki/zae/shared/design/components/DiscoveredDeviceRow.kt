package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.discovery.DiscoveredDevice

/**
 * Строка найденного в сети устройства.
 *
 * Показываются только имя и адрес: обнаружение не даёт доступа к
 * профилям и не позволяет управлять туннелем.
 *
 * @param device найденное устройство.
 * @param modifier модификатор.
 * @param onClick обработчик выбора.
 */
@Composable
fun DiscoveredDeviceRow(
    device: DiscoveredDevice,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.medium)

    var focused by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, shape)
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) tokens.colors.primary else tokens.colors.outline,
                shape = shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(tokens.spacing.large),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
        ) {
            Text(
                text = device.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )
            Text(
                text = "${device.host}:${device.port}",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )
        }
    }
}
