package io.github.yokitoki.zae.tv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.components.OrbitIndicator
import io.github.yokitoki.zae.shared.design.components.formatConnectionTime
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.home_action_connect
import io.github.yokitoki.zae.shared.resources.home_action_disconnect
import io.github.yokitoki.zae.shared.resources.home_next_profile
import io.github.yokitoki.zae.shared.resources.home_vpn_connecting
import io.github.yokitoki.zae.shared.resources.home_vpn_connected
import io.github.yokitoki.zae.shared.resources.home_vpn_disconnected
import org.jetbrains.compose.resources.stringResource as sharedStringResource

/**
 * Главный экран приложения на телевизоре.
 *
 * Экран устроен как в прототипе: крупный орбитальный индикатор в центре,
 * под ним состояние подключения, имя профиля и время соединения, а внизу —
 * широкая кнопка подключения.
 *
 * Индикатор и кнопка показывают одно и то же состояние туннеля, поэтому
 * картинка и надпись не могут разойтись.
 *
 * @param container сборка общего кода приложения.
 * @param controller действия подключения.
 * @param onConnect вызывается при нажатии на кнопку подключения.
 * @param onOpenDetails вызывается при выборе имени профиля: открывается
 *   вложенный экран со сведениями о профиле и диагностикой туннеля.
 * @param modifier модификатор макета.
 */
@Composable
fun TvHomeScreen(
    container: ZaeAppContainer,
    controller: TvConnectionController,
    onConnect: (io.github.yokitoki.zae.shared.domain.Profile) -> Unit,
    onOpenDetails: (io.github.yokitoki.zae.shared.domain.Profile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val profilesState by container.profilesHolder.state.collectAsState()
    val sessions by container.connectionHolder.sessions.collectAsState()
    val sharedError by container.connectionHolder.errorMessage.collectAsState()
    val isBusy by container.connectionHolder.isBusy.collectAsState()
    val controllerMessage by controller.message.collectAsState()

    val session = sessions.firstOrNull { it.state.isActive } ?: sessions.firstOrNull()
    val tunnelState = session?.state ?: TunnelState.IDLE
    val selectedProfile = profilesState.profiles
        .firstOrNull { it.id == profilesState.selectedProfileId }
        ?: profilesState.profiles.firstOrNull()
    val nextProfile = profilesState.orderedProfiles
        .firstOrNull { it.id != selectedProfile?.id }

    val connectFocus = remember { FocusRequester() }
    val requestConnect = rememberConsentRequest(controller)

    // Профили перечитываются при открытии экрана: список мог измениться
    // импортом или удалением.
    LaunchedEffect(Unit) {
        container.profilesHolder.refresh()
    }

    // Фокус встаёт на кнопку подключения: это главное действие экрана, и
    // после возврата с вложенного экрана пользователь продолжает с него.
    // Запрос повторяется: элемент может быть ещё не прикреплён к
    // иерархии, и первый запрос молча ничего не даёт.
    LaunchedEffect(Unit) {
        repeat(FOCUS_REQUEST_ATTEMPTS) { attempt ->
            withFrameNanos { }
            val requested = runCatching { connectFocus.requestFocus() }
                .getOrDefault(false)
            if (requested) {
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(FOCUS_REQUEST_DELAY_MS)
        }
    }

    // Отзыв разрешения VPN возвращает фокус на управляющий элемент —
    // кнопку подключения, которой пользователь инициировал туннель.
    val revokeReason = androidx.compose.ui.res.stringResource(
        io.github.yokitoki.zae.tv.R.string.tv_error_vpn_revoked,
    )
    LaunchedEffect(session?.state, session?.errorMessage) {
        if (session?.state == TunnelState.ERROR && session.errorMessage == revokeReason) {
            runCatching { connectFocus.requestFocus() }
        }
    }

    // Содержимое центрируется, но при нехватке места экран прокручивается:
    // на телевизоре с крупным шрифтом содержимое не должно обрезаться.
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(vertical = tokens.spacing.medium),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraLarge),
        ) {
                OrbitIndicator(
                    state = tunnelState,
                    modifier = Modifier.size(224.dp),
                    showCenter = true,
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
                    modifier = Modifier.widthIn(max = 640.dp),
                ) {
                    Text(
                        text = sharedStringResource(tunnelState.homePhaseResource()),
                        style = MaterialTheme.typography.displayMedium,
                        color = tokens.colors.onBackground,
                        textAlign = TextAlign.Center,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.large),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        if (selectedProfile != null) {
                            // Имя профиля — точка входа в сведения о профиле и
                            // диагностику туннеля: на телевизоре отдельного
                            // списка деталей нет.
                            TvFocusable(
                                onActivate = { onOpenDetails(selectedProfile) },
                                shape = RoundedCornerShape(tokens.radii.small),
                            ) { focused ->
                                Text(
                                    text = selectedProfile.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (focused) {
                                        tokens.colors.primary
                                    } else {
                                        tokens.colors.muted
                                    },
                                )
                            }
                        }

                        if (tunnelState == TunnelState.CONNECTED) {
                            Text(
                                text = formatConnectionTime(session?.stats?.connectedSeconds ?: 0),
                                style = MaterialTheme.typography.titleLarge,
                                color = tokens.colors.primary,
                            )
                        }
                    }

                    if (nextProfile != null) {
                        Text(
                            text = sharedStringResource(Res.string.home_next_profile, nextProfile.name),
                            style = MaterialTheme.typography.bodyLarge,
                            color = tokens.colors.muted,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                TvHomeButton(
                    label = sharedStringResource(
                        if (tunnelState.occupiesTunnel) {
                            Res.string.home_action_disconnect
                        } else {
                            Res.string.home_action_connect
                        },
                    ),
                    enabled = !isBusy,
                    focusRequester = connectFocus,
                    onActivate = {
                        selectedProfile?.let { onConnect(it) }
                    },
                )

            val message = controllerMessage ?: sharedError ?: session?.errorMessage
            if (message != null) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.danger,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/**
 * Широкая кнопка подключения на главном экране.
 *
 * Пока сессия занимает туннель, кнопка отключает её, а не начинает второе
 * подключение.
 *
 * @param label надпись на кнопке.
 * @param enabled доступна ли кнопка.
 * @param focusRequester запросчик фокуса кнопки.
 * @param onActivate действие по «OK».
 */
@Composable
private fun TvHomeButton(
    label: String,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onActivate: () -> Unit,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.medium)

    TvFocusable(
        onActivate = onActivate,
        enabled = enabled,
        focusRequester = focusRequester,
        shape = shape,
        backgroundColor = tokens.colors.primary,
    ) { focused ->
        Box(
            modifier = Modifier
                .widthIn(min = 240.dp, max = 352.dp)
                .heightIn(min = 64.dp)
                .padding(horizontal = tokens.spacing.extraLarge, vertical = tokens.spacing.medium),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onPrimary,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * Сколько раз повторяется запрос фокуса на кнопку подключения.
 */
private const val FOCUS_REQUEST_ATTEMPTS = 5

/**
 * Пауза между попытками запросить фокус, в миллисекундах.
 */
private const val FOCUS_REQUEST_DELAY_MS = 100L

/**
 * Ресурс с надписью состояния для главного экрана.
 *
 * Формулировки отличаются от общих состояний туннеля: главный экран
 * говорит о VPN, а не о туннеле.
 */
@Composable
internal fun TunnelState.homePhaseResource(): org.jetbrains.compose.resources.StringResource = when (this) {
    TunnelState.IDLE,
    TunnelState.ERROR,
    -> Res.string.home_vpn_disconnected

    TunnelState.CONNECTING,
    TunnelState.AUTHENTICATING,
    TunnelState.DISCONNECTING,
    -> Res.string.home_vpn_connecting

    TunnelState.CONNECTED -> Res.string.home_vpn_connected
}
