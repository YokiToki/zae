package io.github.yokitoki.zae.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.components.ZaeBanner
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.discovery.DeviceDiscovery
import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_open_action
import io.github.yokitoki.zae.shared.resources.screen_back_action
import io.github.yokitoki.zae.shared.resources.screen_configs_title
import io.github.yokitoki.zae.shared.resources.screen_settings_title
import io.github.yokitoki.zae.tv.R
import io.github.yokitoki.zae.tv.navigation.TvDestination
import io.github.yokitoki.zae.tv.navigation.TvNavigationStack
import io.github.yokitoki.zae.tv.vpn.VpnState
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.compose.resources.stringResource as sharedStringResource

/**
 * Корневой экран приложения на Android TV.
 *
 * Экран собирает общий код приложения и платформенные правила телевизора:
 * навигацию с аппаратной кнопкой «Назад», явную индикацию фокуса и
 * безопасные отступы от системного интерфейса.
 *
 * Раскладка повторяет прототип: шапка с баннером и переходами, под ней
 * содержимое текущего экрана.
 *
 * @param container сборка общего кода приложения.
 * @param discovery обнаружение соседних устройств.
 * @param modifier модификатор макета.
 */
@Composable
fun TvApp(
    container: ZaeAppContainer,
    discovery: DeviceDiscovery,
    modifier: Modifier = Modifier,
) {
    val navigation = remember { TvNavigationStack() }
    val stack by navigation.stack.collectAsState()
    val current = stack.last()

    // Аппаратная кнопка «Назад»: на вложенном экране возвращает на
    // предыдущий экран, на корневом — закрывает приложение. Второй случай
    // оставлен системе: обработчик здесь просто не включён.
    BackHandler(enabled = navigation.canGoBack) {
        navigation.pop()
    }

    val context = LocalContext.current
    val controller = remember(context) { TvConnectionController(context, container) }
    val requestConnect = rememberConsentRequest(controller)

    Column(
        modifier = modifier
            .fillMaxSize()
            // Безопасная зона: содержимое не заезжает под системный
            // интерфейс телевизора (часы, системные уведомления).
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        TvHeader(
            current = current,
            onOpenConfigs = { navigation.push(TvDestination.Configs) },
            onOpenPairing = { navigation.push(TvDestination.Pairing) },
            onOpenSettings = { navigation.push(TvDestination.Settings) },
            onBack = { navigation.pop() },
        )

        when (current) {
            is TvDestination.Root -> TvHomeScreen(
                container = container,
                controller = controller,
                onConnect = { profile ->
                    // Пока сессия занимает туннель (в том числе ждёт
                    // учётных данных), кнопка отключает её, а не начинает
                    // второе подключение.
                    val session = container.connectionHolder.sessions.value
                        .firstOrNull { it.state.isActive }
                    val state = session?.state ?: TunnelState.IDLE
                    if (state.occupiesTunnel) {
                        controller.disconnect()
                    } else {
                        requestConnect(profile)
                    }
                },
                onOpenDetails = { profile ->
                    navigation.push(TvDestination.ProfileDetails(profile.id))
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = tokensPadding()),
            )

            is TvDestination.Configs -> TvConfigsScreen(
                container = container,
                onProfileSelected = { navigation.popToRoot() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = tokensPadding()),
            )

            is TvDestination.Settings -> TvSettingsScreen(
                container = container,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = tokensPadding()),
            )

            is TvDestination.ProfileDetails -> TvProfileDetailsScreen(
                profileId = current.profileId,
                container = container,
                controller = controller,
                onBack = { navigation.pop() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = tokensPadding()),
            )

            is TvDestination.Pairing -> TvPairingScreen(
                container = container,
                discovery = discovery,
                onBack = { navigation.pop() },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = tokensPadding()),
            )
        }
    }
}

/**
 * Шапка приложения: баннер и переходы между экранами.
 *
 * На вложенном экране вместо переходов показывается кнопка «Назад»:
 * на телевизоре пользователь может не знать про аппаратную кнопку.
 *
 * @param current текущий экран.
 * @param onOpenConfigs переход к конфигурациям.
 * @param onOpenPairing переход к сопряжению.
 * @param onOpenSettings переход к настройкам.
 * @param onBack возврат назад.
 */
@Composable
private fun TvHeader(
    current: TvDestination,
    onOpenConfigs: () -> Unit,
    onOpenPairing: () -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val tokens = zaeTokens()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = tokens.spacing.large, vertical = tokens.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        ZaeBanner(modifier = Modifier.size(width = 160.dp, height = 90.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium)) {
            if (current is TvDestination.Root) {
                TvHeaderButton(
                    label = sharedStringResource(Res.string.screen_configs_title),
                    onActivate = onOpenConfigs,
                )
                TvHeaderButton(
                    label = sharedStringResource(Res.string.pairing_open_action),
                    onActivate = onOpenPairing,
                )
                TvHeaderButton(
                    label = sharedStringResource(Res.string.screen_settings_title),
                    onActivate = onOpenSettings,
                )
            } else {
                TvHeaderButton(
                    label = sharedStringResource(Res.string.screen_back_action),
                    onActivate = onBack,
                )
            }
        }
    }
}

/**
 * Кнопка шапки.
 *
 * @param label надпись на кнопке.
 * @param onActivate действие по «OK».
 */
@Composable
private fun TvHeaderButton(
    label: String,
    onActivate: () -> Unit,
) {
    val tokens = zaeTokens()

    TvFocusable(
        onActivate = onActivate,
        shape = RoundedCornerShape(tokens.radii.small),
        backgroundColor = tokens.colors.control,
    ) { focused ->
        Text(
            text = label,
            modifier = Modifier.padding(
                horizontal = tokens.spacing.large,
                vertical = tokens.spacing.medium,
            ),
            style = MaterialTheme.typography.titleMedium,
            color = if (focused) tokens.colors.primary else tokens.colors.onBackground,
        )
    }
}

/**
 * Горизонтальный отступ содержимого экрана.
 */
@Composable
private fun tokensPadding(): androidx.compose.ui.unit.Dp = zaeTokens().spacing.large

/**
 * Состояние VPN, доступное интерфейсу.
 *
 * Состояние обновляется сервисом из разных потоков, поэтому оно попадает
 * в интерфейс через поток состояния: так обновление не происходит вне
 * потока интерфейса.
 */
@Composable
fun rememberVpnSnapshot(): State<VpnState.Snapshot> {
    val flow = remember { MutableStateFlow(VpnState.snapshot()) }
    DisposableEffect(Unit) {
        val listener = VpnState.Listener { snapshot -> flow.value = snapshot }
        VpnState.addListener(listener)
        onDispose { VpnState.removeListener(listener) }
    }
    return flow.collectAsState()
}

/**
 * Признак того, что состояние туннеля означает «туннель не работает».
 *
 * @see TunnelState.isSettled
 */
internal val TunnelState.occupiesTunnel: Boolean
    get() = this != TunnelState.IDLE && this != TunnelState.ERROR

/**
 * Локализованный текст состояния туннеля.
 *
 * Общий код прячет свою функцию под `internal`, поэтому Android TV
 * определяет текст сам — по ресурсам платформенного модуля.
 */
@Composable
internal fun TunnelState.localizedStateLabel(): String = stringResource(labelResource())

/** Ресурс с текстом состояния туннеля. */
private fun TunnelState.labelResource(): Int = when (this) {
    TunnelState.IDLE -> R.string.tv_state_idle
    TunnelState.CONNECTING -> R.string.tv_state_connecting
    TunnelState.AUTHENTICATING -> R.string.tv_state_authenticating
    TunnelState.CONNECTED -> R.string.tv_state_connected
    TunnelState.DISCONNECTING -> R.string.tv_state_disconnecting
    TunnelState.ERROR -> R.string.tv_state_error
}
