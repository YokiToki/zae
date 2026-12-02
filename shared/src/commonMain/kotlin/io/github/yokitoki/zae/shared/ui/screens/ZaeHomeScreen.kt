package io.github.yokitoki.zae.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.Profile

/**
 * Общий домашний экран приложения.
 *
 * Собирает список профилей и состояние соединения из общего state holder.
 * Платформенные приложения показывают этот экран как есть: различается
 * только раскладка вокруг него.
 *
 * @param container сборка общего кода приложения.
 */
@Composable
fun ZaeHomeScreen(
    container: ZaeAppContainer,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val profilesState by container.profilesHolder.state.collectAsState()
    val sessions by container.connectionHolder.sessions.collectAsState()
    val errorMessage by container.connectionHolder.errorMessage.collectAsState()
    val isBusy by container.connectionHolder.isBusy.collectAsState()

    val activeSession = sessions.firstOrNull { it.state.isActive } ?: sessions.firstOrNull()
    val selectedProfile = profilesState.profiles
        .firstOrNull { it.id == profilesState.selectedProfileId }
        ?: profilesState.profiles.firstOrNull()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.large),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.large),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                ProfilesScreen(
                    state = profilesState,
                    onSelect = { profile -> container.profilesHolder.selectProfile(profile.id) },
                    modifier = Modifier.fillMaxWidth(),
                    onImport = { container.profilesHolder.refresh() },
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                ConnectionScreen(
                    state = container.connectionHolder.screenState(),
                    onToggle = {
                        val profile = selectedProfile
                        if (activeSession?.state?.isActive == true) {
                            container.connectionHolder.disconnect()
                        } else if (profile != null) {
                            container.connectionHolder.connect(profile)
                        }
                    },
                )

                if (isBusy) {
                    Text(
                        text = "Подключение…",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.onSurfaceVariant,
                    )
                }
            }
        }

        errorMessage?.let { message ->
            Text(
                text = message,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                color = tokens.colors.error,
            )
        }
    }
}
