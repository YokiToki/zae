package io.github.yokitoki.zae.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.components.formatBytes
import io.github.yokitoki.zae.shared.design.components.trafficUnits
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.discovery.DeviceDiscovery
import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.pairing_open_action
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

    when (current) {
        is TvDestination.Root -> TvRootScreen(
            container = container,
            controller = controller,
            onOpenProfile = { profile ->
                navigation.push(TvDestination.ProfileDetails(profile.id))
            },
            onOpenPairing = {
                navigation.push(TvDestination.Pairing)
            },
            modifier = modifier,
        )

        is TvDestination.ProfileDetails -> TvProfileDetailsScreen(
            profileId = current.profileId,
            container = container,
            controller = controller,
            onBack = { navigation.pop() },
            modifier = modifier,
        )

        is TvDestination.Pairing -> TvPairingScreen(
            container = container,
            discovery = discovery,
            onBack = { navigation.pop() },
            modifier = modifier,
        )
    }
}

/**
 * Корневой экран: список профилей и кнопка соединения.
 *
 * @param container сборка общего кода приложения.
 * @param controller действия подключения.
 * @param onOpenProfile вызывается при выборе профиля.
 * @param onOpenPairing вызывается при переходе к сопряжению.
 * @param modifier модификатор макета.
 */
@Composable
fun TvRootScreen(
    container: ZaeAppContainer,
    controller: TvConnectionController,
    onOpenProfile: (Profile) -> Unit,
    onOpenPairing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val profilesState by container.profilesHolder.state.collectAsState()
    val sessions by container.connectionHolder.sessions.collectAsState()
    val sharedError by container.connectionHolder.errorMessage.collectAsState()
    val isBusy by container.connectionHolder.isBusy.collectAsState()
    val controllerMessage by controller.message.collectAsState()
    val vpnSnapshot by rememberVpnSnapshot()

    val session = sessions.firstOrNull { it.state.isActive } ?: sessions.firstOrNull()
    val tunnelState = session?.state ?: TunnelState.IDLE
    val selectedProfile = profilesState.profiles
        .firstOrNull { it.id == profilesState.selectedProfileId }
        ?: profilesState.profiles.firstOrNull()

    val connectFocus = remember { FocusRequester() }
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    val context = LocalContext.current
    val requestConnect = rememberConsentRequest(controller)

    // Профили перечитываются при открытии экрана: список мог измениться
    // импортом или удалением.
    LaunchedEffect(Unit) {
        container.profilesHolder.refresh()
    }

    // Фокус возвращается на выбранный профиль: после возврата с вложенного
    // экрана пользователь продолжает с того места, где остановился.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        val target = selectedProfile?.let { focusRequesters[it.id.value] }
        if (target != null) {
            runCatching { target.requestFocus() }
        } else {
            runCatching { connectFocus.requestFocus() }
        }
    }

    // Отзыв разрешения VPN возвращает фокус на управляющий элемент —
    // кнопку подключения, которой пользователь инициировал туннель.
    val revokeReason = stringResource(R.string.tv_error_vpn_revoked)
    LaunchedEffect(session?.state, session?.errorMessage) {
        if (session?.state == TunnelState.ERROR && session.errorMessage == revokeReason) {
            runCatching { connectFocus.requestFocus() }
        }
    }

    val units = trafficUnits()

    Row(
        modifier = modifier
            .fillMaxSize()
            // Безопасная зона: содержимое не заезжает под системный
            // интерфейс телевизора (часы, системные уведомления).
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(tokens.spacing.large),
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.large),
    ) {
        Column(
            modifier = Modifier
                .weight(0.45f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.displayMedium,
                color = tokens.colors.onBackground,
            )
            Text(
                text = stringResource(R.string.tv_profiles_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onSurfaceVariant,
            )

            if (profilesState.isEmpty) {
                Text(
                    text = stringResource(R.string.tv_profiles_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = tokens.colors.onBackground,
                )
                Text(
                    text = stringResource(R.string.tv_profiles_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.onSurfaceVariant,
                )
            } else {
                profilesState.orderedProfiles.forEach { profile ->
                    val requester = remember(profile.id) {
                        FocusRequester().also { focusRequesters[profile.id.value] = it }
                    }
                    TvProfileItem(
                        profile = profile,
                        isSelected = profile.id == selectedProfile?.id,
                        focusRequester = requester,
                        onActivate = {
                            container.profilesHolder.selectProfile(profile.id)
                            onOpenProfile(profile)
                        },
                    )
                }
            }

            // Сопряжение — отдельная задача, а не часть управления
            // туннелем: пункт открывает собственный экран.
            TvFocusable(
                onActivate = onOpenPairing,
                shape = RoundedCornerShape(16.dp),
            ) { focused ->
                Text(
                    text = sharedStringResource(Res.string.pairing_open_action),
                    modifier = Modifier.padding(tokens.spacing.medium),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (focused) tokens.colors.primary else tokens.colors.onSurface,
                )
            }

            Text(
                text = stringResource(R.string.tv_hint_dpad),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )
        }

        Column(
            modifier = Modifier
                .weight(0.55f)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.large, Alignment.CenterVertically),
        ) {
            TvConnectButton(
                state = tunnelState,
                enabled = !isBusy,
                focusRequester = connectFocus,
                onActivate = {
                    // Пока сессия занимает туннель (в том числе ждёт
                    // учётных данных), кнопка отключает её, а не начинает
                    // второе подключение.
                    if (tunnelState.occupiesTunnel) {
                        controller.disconnect()
                    } else {
                        selectedProfile?.let { profile -> requestConnect(profile) }
                    }
                },
            )

            Text(
                text = tunnelState.localizedStateLabel(),
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )

            if (session != null) {
                Text(
                    text = "↓ ${formatBytes(session.stats.bytesIn, units)}   " +
                        "↑ ${formatBytes(session.stats.bytesOut, units)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.onSurfaceVariant,
                )
            }

            val message = controllerMessage ?: sharedError ?: session?.errorMessage
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.error,
                    textAlign = TextAlign.Center,
                )
            }

            if (vpnSnapshot.phase == VpnState.Phase.Revoked) {
                Text(
                    text = revokeReason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.error,
                    textAlign = TextAlign.Center,
                )
            }

            Text(
                text = stringResource(R.string.tv_hint_back_root),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )
        }
    }

    // Запрос сервера на логин и пароль либо на одноразовый код: окно
    // телевизорное, с экранной клавиатурой.
    val challenge = session?.authChallenge?.takeIf { tunnelState == TunnelState.AUTHENTICATING }
    val challengeKey = "${session?.id?.value}|${challenge?.prompt}"

    // Отменённый запрос не показывается снова: пока сессия ждёт ответа,
    // состояние не меняется, и окно всплывало бы при каждом кадре.
    var dismissedChallenge by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(challengeKey) { dismissedChallenge = null }

    if (challenge is AuthChallenge.DynamicChallenge && challengeKey != dismissedChallenge) {
        TvOtpDialog(
            challenge = challenge,
            onSubmit = { code ->
                container.connectionHolder.respondToAuth(AuthResponse.DynamicCode(code))
            },
            onCancel = {
                dismissedChallenge = challengeKey
                container.connectionHolder.cancelAuth()
            },
        )
    } else if (challenge != null && challengeKey != dismissedChallenge) {
        TvAuthDialog(
            challenge = challenge,
            onSubmit = { username, password ->
                container.connectionHolder.respondToAuth(
                    AuthResponse.Credentials(username, password),
                )
            },
            onCancel = {
                dismissedChallenge = challengeKey
                container.connectionHolder.cancelAuth()
            },
        )
    }
}

/**
 * Элемент списка профилей.
 *
 * @param profile профиль.
 * @param isSelected выбран ли профиль.
 * @param focusRequester запросчик фокуса элемента.
 * @param onActivate действие по «OK».
 */
@Composable
private fun TvProfileItem(
    profile: Profile,
    isSelected: Boolean,
    focusRequester: FocusRequester,
    onActivate: () -> Unit,
) {
    val tokens = zaeTokens()
    val typeLabel = stringResource(
        if (profile.tunnelType.isFullTunnel) {
            R.string.tv_type_full
        } else {
            R.string.tv_type_split
        },
    )

    TvFocusable(
        onActivate = onActivate,
        focusRequester = focusRequester,
        shape = RoundedCornerShape(16.dp),
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(tokens.spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
        ) {
            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )
            Text(
                text = typeLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
            )
            if (isSelected) {
                Text(
                    text = "●",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.primary,
                )
            }
            if (focused) {
                Text(
                    text = "▶",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.primary,
                )
            }
        }
    }
}

/**
 * Крупная кнопка соединения для телевизора.
 *
 * @param state состояние туннеля.
 * @param enabled доступна ли кнопка.
 * @param focusRequester запросчик фокуса кнопки.
 * @param onActivate действие по «OK».
 */
@Composable
private fun TvConnectButton(
    state: TunnelState,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onActivate: () -> Unit,
) {
    val tokens = zaeTokens()
    val label = stringResource(
        if (state.occupiesTunnel) {
            R.string.tv_disconnect
        } else {
            R.string.tv_connect
        },
    )

    TvFocusable(
        onActivate = onActivate,
        enabled = enabled,
        focusRequester = focusRequester,
        shape = CircleShape,
    ) { focused ->
        Box(
            modifier = Modifier.size(tokens.sizes.connectButtonSize),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleLarge,
                color = if (focused) tokens.colors.primary else tokens.colors.onSurface,
                textAlign = TextAlign.Center,
            )
        }
    }
}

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
