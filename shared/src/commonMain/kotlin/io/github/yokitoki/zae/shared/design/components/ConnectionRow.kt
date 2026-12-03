package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.home_action_cancel
import io.github.yokitoki.zae.shared.resources.home_action_connect
import io.github.yokitoki.zae.shared.resources.home_action_disconnect
import io.github.yokitoki.zae.shared.resources.home_vpn_connecting
import io.github.yokitoki.zae.shared.resources.home_vpn_connected
import io.github.yokitoki.zae.shared.resources.home_vpn_disconnected
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Строка подключения по прототипу.
 *
 * Строка собирает всё, что нужно знать о подключении в одном месте:
 * индикатор состояния, имя профиля, статус, время соединения и действия.
 * Общий компонент: и настольная версия, и телевизор показывают одно и
 * то же, различаясь только размерами.
 *
 * @param state состояние туннеля.
 * @param profileName имя профиля; может быть пустым.
 * @param connectedSeconds полное число секунд подключения.
 * @param actionLabel подпись на кнопке действия; если пусто, подпись
 *   выбирается по состоянию.
 * @param onAction действие по нажатию на кнопку.
 * @param onDelete удаление конфигурации; если задано, в строке появляется
 *   действие удаления.
 * @param modifier модификатор макета.
 */
@Composable
fun ConnectionRow(
    state: TunnelState,
    profileName: String,
    connectedSeconds: Long,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    showIndicator: Boolean = true,
    onDelete: (() -> Unit)? = null,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.small)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, shape)
            .border(1.dp, tokens.colors.border, shape)
            .padding(tokens.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        if (showIndicator) {
            OrbitIndicator(
                state = state,
                modifier = Modifier.size(32.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
        ) {
            Text(
                text = profileName,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small),
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = stringResource(state.connectionRowStatus()),
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.colors.muted,
                )

                if (state == TunnelState.CONNECTED) {
                    Text(
                        text = formatConnectionTime(connectedSeconds),
                        style = MaterialTheme.typography.labelMedium,
                        color = tokens.colors.primary,
                    )
                }
            }
        }

        Text(
            text = actionLabel ?: stringResource(state.connectionRowAction()),
            style = MaterialTheme.typography.labelLarge,
            color = tokens.colors.primary,
            modifier = Modifier
                .clickable(onClick = onAction)
                .padding(tokens.spacing.small),
        )

        if (onDelete != null) {
            // Удаление конфигурации — необратимое действие, поэтому оно
            // подтверждается отдельно вызывающим кодом.
            Text(
                text = "✕",
                style = MaterialTheme.typography.labelLarge,
                color = tokens.colors.muted,
                modifier = Modifier
                    .clickable(onClick = onDelete)
                    .padding(tokens.spacing.small),
            )
        }
    }
}

/**
 * Текст статуса подключения для строки.
 *
 * @return ресурс с текстом статуса.
 */
fun TunnelState.connectionRowStatus(): StringResource = when (this) {
    TunnelState.IDLE,
    TunnelState.ERROR,
    -> Res.string.home_vpn_disconnected

    TunnelState.CONNECTING,
    TunnelState.AUTHENTICATING,
    TunnelState.DISCONNECTING,
    -> Res.string.home_vpn_connecting

    TunnelState.CONNECTED -> Res.string.home_vpn_connected
}

/**
 * Подпись действия в строке подключения.
 *
 * @return ресурс с текстом действия.
 */
fun TunnelState.connectionRowAction(): StringResource = when (this) {
    TunnelState.CONNECTING,
    TunnelState.AUTHENTICATING,
    TunnelState.DISCONNECTING,
    -> Res.string.home_action_cancel

    TunnelState.CONNECTED -> Res.string.home_action_disconnect

    TunnelState.IDLE,
    TunnelState.ERROR,
    -> Res.string.home_action_connect
}
