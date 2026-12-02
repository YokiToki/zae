package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.pairing.PairingCode
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_back_action
import io.github.yokitoki.zae.shared.resources.pairing_code_ready
import io.github.yokitoki.zae.shared.resources.pairing_searching
import io.github.yokitoki.zae.shared.resources.pairing_title
import io.github.yokitoki.zae.shared.ui.screens.PairingScreen
import org.jetbrains.compose.resources.stringResource

/**
 * Экран сопряжения устройств на macOS.
 *
 * Экран показывает общий список найденных и сопряжённых устройств и
 * управляет жизненным циклом обнаружения: поиск идёт только пока экран
 * открыт, при уходе подписка mDNS снимается — иначе приложение
 * продолжает держать сетевой трафик.
 *
 * @param controller контроллер настольного интерфейса.
 * @param onBack действие «назад»: возврат к основному экрану.
 * @param modifier модификатор макета.
 */
@Composable
fun DesktopPairingScreen(
    controller: DesktopAppController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    // Обнаружение живёт вместе с экраном: пока экран открыт — поиск идёт.
    DisposableEffect(controller) {
        controller.startPairingDiscovery()
        onDispose { controller.stopPairingDiscovery() }
    }

    val pairingState by controller.pairingState.collectAsState()
    val devices by controller.discoveredDevices.collectAsState()

    // Найденные устройства попадают в общее состояние экрана: список
    // показывается общим компонентом `:shared`.
    LaunchedEffect(devices) {
        controller.setDiscoveredDevices(devices)
    }

    val codeReadyText = stringResource(Res.string.pairing_code_ready)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.colors.background)
            .padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.pairing_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onBackground,
            )

            Spacer(modifier = Modifier.weight(1f))

            TextButton(onClick = onBack) {
                Text(
                    text = stringResource(Res.string.pairing_back_action),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        Text(
            text = stringResource(Res.string.pairing_searching),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.onSurfaceVariant,
        )

        PairingScreen(
            state = pairingState,
            modifier = Modifier.fillMaxSize(),
            onDeviceSelected = {
                // Код показывается крупным шрифтом: он вводится на
                // другом устройстве, поэтому генерируется он здесь.
                val code = PairingCode.generate()
                controller.showPairingCode(code.digits, codeReadyText)
            },
            onRevoke = { deviceId -> controller.revokePairedDevice(deviceId) },
            onRemove = { deviceId -> controller.removePairedDevice(deviceId) },
            onCancel = { controller.cancelPairing() },
        )
    }
}
