package io.github.yokitoki.zae.tv.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.discovery.DeviceDiscovery
import io.github.yokitoki.zae.shared.pairing.PairingCode
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_back_action
import io.github.yokitoki.zae.shared.resources.pairing_code_ready
import io.github.yokitoki.zae.shared.resources.pairing_permission_action
import io.github.yokitoki.zae.shared.resources.pairing_permission_required
import io.github.yokitoki.zae.shared.resources.pairing_searching
import io.github.yokitoki.zae.shared.resources.pairing_title
import io.github.yokitoki.zae.shared.ui.screens.PairingScreen
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.stringResource

/**
 * Экран сопряжения устройств на Android TV.
 *
 * Экран отвечает за три платформенные вещи:
 *
 * - **разрешение.** На Android 13 и новее поиск соседних устройств
 *   требует разрешения `NEARBY_WIFI_DEVICES`: без него поиск не
 *   запускается, поэтому разрешение запрашивается до старта обнаружения,
 *   а при отказе показывается понятное сообщение вместо падения;
 * - **жизненный цикл обнаружения.** Поиск идёт только пока экран открыт:
 *   при уходе подписка mDNS снимается, иначе приложение продолжает
 *   держать сетевой трафик;
 * - **фокус.** На телевизоре нет курсора, поэтому у всех элементов,
 *   добавленных на этом экране, явная индикация фокуса.
 *
 * @param container сборка общего кода приложения.
 * @param discovery обнаружение соседних устройств.
 * @param onBack действие «назад»: возврат к корневому экрану.
 * @param modifier модификатор макета.
 */
@Composable
fun TvPairingScreen(
    container: ZaeAppContainer,
    discovery: DeviceDiscovery,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()
    val context = LocalContext.current
    val scope: CoroutineScope = rememberCoroutineScope()

    // Разрешение спрашивается один раз при открытии экрана. На API
    // меньше 33 разрешения нет, поэтому поиск идёт без вопроса.
    val permissionRequired = remember { requiresNearbyWifiPermission(Build.VERSION.SDK_INT) }
    var permissionGranted by remember {
        mutableStateOf(!permissionRequired || hasNearbyWifiPermission(context))
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted
    }

    LaunchedEffect(permissionRequired) {
        if (permissionRequired && !permissionGranted) {
            permissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
        }
    }

    val controller = remember(discovery) {
        TvPairingController(
            discovery = discovery,
            scope = scope,
            displayName = androidDeviceDisplayName(),
        )
    }

    // Обнаружение живёт вместе с экраном: пока экран открыт — поиск идёт,
    // при уходе подписка снимается и служба отзывается.
    LaunchedEffect(permissionGranted) {
        if (permissionGranted) {
            controller.start()
        } else {
            controller.stop()
        }
    }
    DisposableEffect(controller) {
        onDispose { controller.stop() }
    }

    val devices by discovery.devices.collectAsState()
    val pairingState by container.pairingHolder.state.collectAsState()

    // Найденные устройства попадают в общее состояние экрана: список
    // показывается общим компонентом `:shared`.
    LaunchedEffect(devices) {
        container.pairingHolder.setDiscoveredDevices(devices)
    }

    val backFocus = remember { FocusRequester() }
    val codeReadyText = stringResource(Res.string.pairing_code_ready)

    Column(
        modifier = modifier
            .fillMaxSize()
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

            TvFocusable(
                onActivate = onBack,
                focusRequester = backFocus,
            ) { focused ->
                Text(
                    text = stringResource(Res.string.pairing_back_action),
                    modifier = Modifier.padding(tokens.spacing.medium),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (focused) tokens.colors.primary else tokens.colors.onSurface,
                )
            }
        }

        // Фокус сначала стоит на кнопке «назад»: с неё начинается
        // просмотр экрана, а не с середины списка.
        LaunchedEffect(Unit) {
            runCatching { backFocus.requestFocus() }
        }

        if (!permissionGranted) {
            Text(
                text = stringResource(Res.string.pairing_permission_required),
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.error,
            )

            TvFocusable(
                onActivate = {
                    permissionLauncher.launch(Manifest.permission.NEARBY_WIFI_DEVICES)
                },
            ) { focused ->
                Text(
                    text = stringResource(Res.string.pairing_permission_action),
                    modifier = Modifier.padding(tokens.spacing.medium),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (focused) tokens.colors.primary else tokens.colors.onSurface,
                )
            }
        } else {
            Text(
                text = stringResource(Res.string.pairing_searching),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )

            PairingScreen(
                state = pairingState,
                modifier = Modifier.fillMaxSize(),
                onDeviceSelected = {
                    // Код показывается крупным шрифтом: он вводится
                    // на другом устройстве, поэтому генерируется он
                    // здесь, а не набирается вручную на телевизоре.
                    val code = PairingCode.generate()
                    container.pairingHolder.startPairing(statusText = codeReadyText)
                    container.pairingHolder.showCode(code.digits)
                },
                onRevoke = { deviceId -> container.pairingHolder.revoke(deviceId) },
                onRemove = { deviceId -> container.pairingHolder.remove(deviceId) },
                onCancel = { container.pairingHolder.cancel() },
            )
        }
    }
}
