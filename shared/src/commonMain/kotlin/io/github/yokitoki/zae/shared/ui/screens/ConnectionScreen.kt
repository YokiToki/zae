package io.github.yokitoki.zae.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.yokitoki.zae.shared.design.components.ConnectButton
import io.github.yokitoki.zae.shared.design.components.StatusRow
import io.github.yokitoki.zae.shared.design.components.localizedLabel
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.ui.state.ConnectionScreenState

/**
 * Общий экран состояния соединения.
 *
 * Содержит круглую кнопку соединения и строку состояния с counters.
 * Обе платформы используют один и тот же компонент: различается только
 * то, как нажатие на кнопку обрабатывается.
 *
 * @param state состояние экрана.
 * @param onToggle обработчик нажатия на кнопку соединения.
 */
@Composable
fun ConnectionScreen(
    state: ConnectionScreenState,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    stateLabel: String? = null,
    progress: Float? = null,
) {
    val tokens = zaeTokens()
    val session = state.session
    val tunnelState = session?.state ?: TunnelState.IDLE

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.large),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ConnectButton(
            state = tunnelState,
            progress = progress,
            enabled = !state.isBusy,
            onClick = onToggle,
        )

        if (session != null) {
            StatusRow(
                state = session.state,
                stats = session.stats,
                stateLabel = stateLabel ?: tunnelState.localizedLabel(),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        state.errorMessage?.let { message ->
            Text(
                text = message,
                modifier = Modifier.padding(horizontal = tokens.spacing.large),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.danger,
            )
        }
    }
}
