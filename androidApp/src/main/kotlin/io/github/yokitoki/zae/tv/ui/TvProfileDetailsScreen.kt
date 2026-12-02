package io.github.yokitoki.zae.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.tv.R

/**
 * Вложенный экран: сведения о профиле и диагностика туннеля.
 *
 * Экран открывается из корневого по «OK» на профиле. Кнопка «Назад»
 * аппаратного пульта возвращает на корневой экран, а экранная кнопка
 * «Назад» делает то же самое — на телевизоре пользователь может не знать
 * про аппаратную кнопку.
 *
 * @param profileId профиль, который открыт.
 * @param container сборка общего кода приложения.
 * @param controller действия подключения.
 * @param onBack возврат на корневой экран.
 * @param modifier модификатор макета.
 */
@Composable
fun TvProfileDetailsScreen(
    profileId: ProfileId,
    container: ZaeAppContainer,
    controller: TvConnectionController,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val profilesState by container.profilesHolder.state.collectAsState()
    val sessions by container.connectionHolder.sessions.collectAsState()
    val controllerMessage by controller.message.collectAsState()

    val profile = profilesState.profiles.firstOrNull { it.id == profileId }
    val session = sessions.firstOrNull { it.profileId == profileId }
        ?: sessions.firstOrNull { it.state.isActive }
    val tunnelState = session?.state ?: TunnelState.IDLE

    val actionFocus = remember { FocusRequester() }
    val backFocus = remember { FocusRequester() }
    val requestConnect = rememberConsentRequest(controller)

    // При открытии экрана фокус встаёт на первый элемент управления.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { actionFocus.requestFocus() }
    }

    val typeLabel = stringResource(
        if (profile?.tunnelType?.isFullTunnel == true) {
            R.string.tv_type_full
        } else {
            R.string.tv_type_split
        },
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Text(
            text = profile?.name ?: stringResource(R.string.tv_profile_unknown),
            style = MaterialTheme.typography.displayMedium,
            color = tokens.colors.onBackground,
        )

        DetailRow(label = stringResource(R.string.tv_label_type), value = typeLabel)

        val remotes = profile?.metadata?.remotes.orEmpty()
        DetailRow(
            label = stringResource(R.string.tv_label_server),
            value = remotes.joinToString(", ") { "${it.host}:${it.port}" }
                .ifEmpty { stringResource(R.string.tv_value_unknown) },
        )

        DetailRow(
            label = stringResource(R.string.tv_diag_routes),
            value = profile?.metadata?.routeCount?.toString()
                ?: stringResource(R.string.tv_value_unknown),
        )

        Text(
            text = stringResource(R.string.tv_diag_title),
            style = MaterialTheme.typography.titleLarge,
            color = tokens.colors.onSurfaceVariant,
        )

        DetailRow(
            label = stringResource(R.string.tv_diag_interface),
            value = session?.tunnelInterface ?: stringResource(R.string.tv_value_unknown),
        )

        DetailRow(
            label = stringResource(R.string.tv_diag_mtu),
            value = session?.tunnelMtu?.toString() ?: stringResource(R.string.tv_value_unknown),
        )

        DetailRow(
            label = stringResource(R.string.tv_diag_dns),
            value = session?.tunnelDnsServers?.joinToString(", ").orEmpty()
                .ifEmpty { stringResource(R.string.tv_value_unknown) },
        )

        Text(
            text = tunnelState.localizedStateLabel(),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.onSurface,
        )

        val message = controllerMessage ?: session?.errorMessage
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.error,
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.large),
        ) {
            TvFocusable(
                onActivate = {
                    if (tunnelState.occupiesTunnel) {
                        controller.disconnect()
                    } else {
                        profile?.let { requestConnect(it) }
                    }
                },
                focusRequester = actionFocus,
                shape = RoundedCornerShape(16.dp),
            ) { focused ->
                Text(
                    text = stringResource(
                        if (tunnelState.isActive) {
                            R.string.tv_disconnect
                        } else {
                            R.string.tv_connect
                        },
                    ),
                    modifier = Modifier.padding(tokens.spacing.large),
                    style = MaterialTheme.typography.titleLarge,
                    color = if (focused) tokens.colors.primary else tokens.colors.onSurface,
                )
            }

            TvFocusable(
                onActivate = onBack,
                focusRequester = backFocus,
                shape = RoundedCornerShape(16.dp),
            ) { focused ->
                Text(
                    text = stringResource(R.string.tv_action_back),
                    modifier = Modifier.padding(tokens.spacing.large),
                    style = MaterialTheme.typography.titleLarge,
                    color = if (focused) tokens.colors.primary else tokens.colors.onSurface,
                )
            }
        }

        Text(
            text = stringResource(R.string.tv_hint_back_nested),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.onSurfaceVariant,
        )
    }
}

/**
 * Строка «параметр — значение».
 *
 * @param label название параметра.
 * @param value значение.
 */
@Composable
private fun DetailRow(label: String, value: String) {
    val tokens = zaeTokens()
    Row(
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tokens.colors.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = tokens.colors.onSurface,
        )
    }
}
