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
import io.github.yokitoki.zae.shared.pairing.PairedDevice
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_remove_action
import io.github.yokitoki.zae.shared.resources.pairing_revoke_action
import io.github.yokitoki.zae.shared.resources.pairing_revoked
import io.github.yokitoki.zae.shared.resources.pairing_status_paired
import org.jetbrains.compose.resources.stringResource

/**
 * Строка списка сопряжённых устройств.
 *
 * @param device сопряжённое устройство.
 * @param modifier модификатор.
 * @param onRevoke обработчик отзыва.
 * @param onRemove обработчик удаления из списка.
 */
@Composable
fun PairedDeviceRow(
    device: PairedDevice,
    modifier: Modifier = Modifier,
    onRevoke: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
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
                text = if (device.isRevoked) {
                    stringResource(Res.string.pairing_revoked)
                } else {
                    stringResource(Res.string.pairing_status_paired)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (device.isRevoked) tokens.colors.warning else tokens.colors.onSurfaceVariant,
            )
        }

        if (device.isRevoked) {
            onRemove?.let { action ->
                Text(
                    text = stringResource(Res.string.pairing_remove_action),
                    modifier = Modifier
                        .clickable(onClick = action)
                        .padding(tokens.spacing.small),
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.primary,
                )
            }
        } else {
            onRevoke?.let { action ->
                Text(
                    text = stringResource(Res.string.pairing_revoke_action),
                    modifier = Modifier
                        .clickable(onClick = action)
                        .padding(tokens.spacing.small),
                    style = MaterialTheme.typography.labelLarge,
                    color = tokens.colors.error,
                )
            }
        }
    }
}
