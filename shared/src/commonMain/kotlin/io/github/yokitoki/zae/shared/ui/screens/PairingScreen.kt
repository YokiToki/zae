package io.github.yokitoki.zae.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.yokitoki.zae.shared.design.components.DiscoveredDeviceRow
import io.github.yokitoki.zae.shared.design.components.PairedDeviceRow
import io.github.yokitoki.zae.shared.design.components.PairingCodeView
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.discovery.DiscoveredDevice
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_cancel
import io.github.yokitoki.zae.shared.resources.pairing_code_hint
import io.github.yokitoki.zae.shared.resources.pairing_empty
import io.github.yokitoki.zae.shared.resources.pairing_found_title
import io.github.yokitoki.zae.shared.resources.pairing_paired_title
import io.github.yokitoki.zae.shared.ui.state.PairingScreenState
import org.jetbrains.compose.resources.stringResource

/**
 * Экран сопряжения устройств.
 *
 * Экран показывает три вещи: код сопряжения (когда идёт операция),
 * найденные в сети устройства и список уже сопряжённых.
 *
 * @param state состояние экрана.
 * @param modifier модификатор.
 * @param onDeviceSelected обработчик выбора найденного устройства.
 * @param onRevoke обработчик отзыва устройства.
 * @param onRemove обработчик удаления устройства из списка.
 * @param onCancel обработчик отмены текущей операции.
 */
@Composable
fun PairingScreen(
    state: PairingScreenState,
    modifier: Modifier = Modifier,
    onDeviceSelected: ((DiscoveredDevice) -> Unit)? = null,
    onRevoke: ((String) -> Unit)? = null,
    onRemove: ((String) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
) {
    val tokens = zaeTokens()

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.large),
    ) {
        state.code?.let { code ->
            PairingCodeView(
                code = code,
                hint = stringResource(Res.string.pairing_code_hint),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        state.statusText?.let { status ->
            Text(
                text = status,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )
        }

        if (state.devices.isNotEmpty()) {
            Text(
                text = stringResource(Res.string.pairing_found_title),
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onBackground,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
            ) {
                items(items = state.devices, key = { it.id }) { device ->
                    DiscoveredDeviceRow(
                        device = device,
                        onClick = onDeviceSelected?.let { action -> { action(device) } },
                    )
                }
            }
        }

        Text(
            text = stringResource(Res.string.pairing_paired_title),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.onBackground,
        )

        if (state.pairedDevices.isEmpty()) {
            Text(
                text = stringResource(Res.string.pairing_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
            ) {
                items(items = state.pairedDevices, key = { it.deviceId }) { device ->
                    PairedDeviceRow(
                        device = device,
                        onRevoke = onRevoke?.let { action -> { action(device.deviceId) } },
                        onRemove = onRemove?.let { action -> { action(device.deviceId) } },
                    )
                }
            }
        }

        state.errorMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.error,
            )
        }

        if (state.isPairing && onCancel != null) {
            TextButton(onClick = onCancel) {
                Text(stringResource(Res.string.pairing_cancel))
            }
        }
    }
}
