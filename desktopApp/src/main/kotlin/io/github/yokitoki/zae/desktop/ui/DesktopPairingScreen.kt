package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.pairing.PairingCode
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_back_action
import io.github.yokitoki.zae.shared.resources.pairing_revoke_action
import io.github.yokitoki.zae.shared.resources.pairing_revoke_confirm_text
import io.github.yokitoki.zae.shared.resources.pairing_revoke_confirm_title
import io.github.yokitoki.zae.shared.resources.pairing_code_ready
import io.github.yokitoki.zae.shared.resources.pairing_searching
import io.github.yokitoki.zae.shared.resources.pairing_title
import io.github.yokitoki.zae.shared.ui.screens.PairingScreen
import org.jetbrains.compose.resources.stringResource

/**
 * Сопряжение устройств в модальном окне macOS.
 *
 * Окно показывает список найденных и сопряжённых устройств и управляет
 * жизненным циклом обнаружения: поиск идёт только пока окно открыто, при
 * закрытии подписка mDNS снимается — иначе приложение продолжает
 * держать сетевой трафик.
 *
 * Перенос профилей — действие, которое не должно закрывать основной
 * экран: пользователь может подключаться к туннелю и одновременно
 * выбирать, с какого устройства прислать конфигурацию.
 *
 * @param controller контроллер настольного интерфейса.
 * @param onClose действие «закрыть окно».
 */
@Composable
fun DesktopPairingDialog(
    controller: DesktopAppController,
    onClose: () -> Unit,
) {
    val tokens = zaeTokens()

    Dialog(onDismissRequest = onClose) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp),
            shape = RoundedCornerShape(tokens.radii.large),
            color = tokens.colors.surface,
        ) {
            Column(modifier = Modifier.padding(tokens.spacing.large)) {
                DesktopPairingContent(controller = controller, onBack = onClose)
            }
        }
    }
}

/**
 * Содержимое сопряжения: список устройств, код и отзыв доступа.
 *
 * @param controller контроллер настольного интерфейса.
 * @param onBack действие «назад».
 */
@Composable
private fun DesktopPairingContent(
    controller: DesktopAppController,
    onBack: () -> Unit,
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

    // Устройство, для которого запрошен отзыв доступа; `null` — окно
    // подтверждения закрыто.
    var revokingDeviceId by remember { mutableStateOf<String?>(null) }
    var revokingDeviceName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier.fillMaxWidth(),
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
            color = tokens.colors.muted,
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
            onRevoke = { deviceId ->
                // Отзыв доступа разрывает сопряжение, поэтому требует
                // подтверждения: восстановить его можно только повторным
                // сопряжением.
                val device = pairingState.pairedDevices.firstOrNull { it.deviceId == deviceId }
                revokingDeviceId = deviceId
                revokingDeviceName = device?.displayName ?: deviceId
            },
            onRemove = { deviceId -> controller.removePairedDevice(deviceId) },
            onCancel = { controller.cancelPairing() },
        )
    }

    val revokingId = revokingDeviceId
    if (revokingId != null) {
        DesktopConfirmDialog(
            title = stringResource(Res.string.pairing_revoke_confirm_title),
            text = stringResource(Res.string.pairing_revoke_confirm_text, revokingDeviceName),
            confirmLabel = stringResource(Res.string.pairing_revoke_action),
            onConfirm = {
                controller.revokePairedDevice(revokingId)
                revokingDeviceId = null
            },
            onDismiss = { revokingDeviceId = null },
        )
    }
}
