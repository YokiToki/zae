package io.github.yokitoki.zae.shared.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.yokitoki.zae.shared.design.components.Ipv6Toggle
import io.github.yokitoki.zae.shared.design.components.ProfileCard
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.screen_profiles_empty
import io.github.yokitoki.zae.shared.resources.screen_profiles_empty_hint
import io.github.yokitoki.zae.shared.resources.screen_profiles_import
import io.github.yokitoki.zae.shared.ui.state.ProfilesScreenState
import org.jetbrains.compose.resources.stringResource

/**
 * Общий экран списка профилей.
 *
 * Экран не зависит от платформы: он получает состояние и вызывает
 * обработчики. Android TV и macOS используют его одинаково, различается
 * только раскладка вокруг списка.
 *
 * @param state состояние экрана.
 * @param onSelect обработчик выбора профиля.
 * @param onImport обработчик импорта профиля.
 * @param onDelete обработчик удаления профиля.
 * @param onIpv6AllowedChange обработчик включения и выключения IPv6.
 */
@Composable
fun ProfilesScreen(
    state: ProfilesScreenState,
    onSelect: (Profile) -> Unit,
    modifier: Modifier = Modifier,
    onImport: (() -> Unit)? = null,
    onDelete: ((Profile) -> Unit)? = null,
    emptyTitle: String? = null,
    emptyHint: String? = null,
    importLabel: String? = null,
    onIpv6AllowedChange: ((Profile, Boolean) -> Unit)? = null,
) {
    val tokens = zaeTokens()
    val title = emptyTitle ?: stringResource(Res.string.screen_profiles_empty)
    val hint = emptyHint ?: stringResource(Res.string.screen_profiles_empty_hint)
    val button = importLabel ?: stringResource(Res.string.screen_profiles_import)

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.large),
    ) {
        if (state.isEmpty) {
            EmptyProfiles(
                title = title,
                hint = hint,
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                items(
                    items = state.orderedProfiles,
                    key = { it.id.value },
                ) { profile ->
                    Column(
                        modifier = Modifier.width(tokens.sizes.profileCardWidth),
                        verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
                    ) {
                        ProfileCard(
                            profile = profile,
                            selected = profile.id == state.selectedProfileId,
                            onClick = { onSelect(profile) },
                        )

                        // Переключатель IPv6 есть только у раздельного
                        // туннеля: в полном туннеле IPv6 блокируется
                        // политикой безопасности.
                        if (onIpv6AllowedChange != null) {
                            Ipv6Toggle(
                                tunnelType = profile.tunnelType,
                                allowed = profile.metadata.ipv6Allowed,
                                onAllowedChange = { allowed ->
                                    onIpv6AllowedChange(profile, allowed)
                                },
                            )
                        }
                    }
                }
            }
        }

        state.errorMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.error,
            )
        }

        if (onImport != null) {
            TextButton(onClick = onImport) {
                Text(button)
            }
        }
    }
}

/**
 * Заглушка пустого списка профилей.
 */
@Composable
fun EmptyProfiles(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    Column(
        modifier = modifier.padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.onBackground,
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.onSurfaceVariant,
        )
    }
}
