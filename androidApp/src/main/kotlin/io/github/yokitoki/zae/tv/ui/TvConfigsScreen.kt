package io.github.yokitoki.zae.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.screen_configs_title
import io.github.yokitoki.zae.shared.resources.screen_configs_title
import io.github.yokitoki.zae.shared.resources.screen_default_profile
import org.jetbrains.compose.resources.stringResource as sharedStringResource

/**
 * Экран конфигураций на телевизоре.
 *
 * Список показывает все профили и отмечает тот, что выбран по умолчанию.
 * Выбор профиля делает его профилем по умолчанию: на телевизоре отдельного
 * подтверждения нет, а главный экран сразу показывает выбранный профиль.
 *
 * @param container сборка общего кода приложения.
 * @param onProfileSelected вызывается при выборе профиля.
 * @param modifier модификатор макета.
 */
@Composable
fun TvConfigsScreen(
    container: ZaeAppContainer,
    onProfileSelected: (Profile) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val profilesState by container.profilesHolder.state.collectAsState()
    val focusRequesters = remember { mutableMapOf<String, FocusRequester>() }

    // Профиль по умолчанию — выбранный, а если ничего не выбрано, то
    // первый в списке: именно его главный экран предлагает подключить.
    val defaultProfileId = profilesState.selectedProfileId
        ?: profilesState.orderedProfiles.firstOrNull()?.id

    LaunchedEffect(Unit) {
        container.profilesHolder.refresh()
    }

    // Фокус встаёт на выбранный профиль: после возврата на экран
    // пользователь оказывается на той же строке, что и до ухода.
    LaunchedEffect(profilesState.selectedProfileId) {
        withFrameNanos { }
        val target = profilesState.selectedProfileId?.let { focusRequesters[it.value] }
        if (target != null) {
            runCatching { target.requestFocus() }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.large),
    ) {
        Text(
            text = sharedStringResource(Res.string.screen_configs_title),
            style = MaterialTheme.typography.displayMedium,
            color = tokens.colors.onBackground,
        )

        if (profilesState.isEmpty) {
            Text(
                text = androidx.compose.ui.res.stringResource(io.github.yokitoki.zae.tv.R.string.tv_profiles_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = tokens.colors.onBackground,
            )
            Text(
                text = androidx.compose.ui.res.stringResource(io.github.yokitoki.zae.tv.R.string.tv_profiles_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.muted,
            )
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
            ) {
                profilesState.orderedProfiles.forEach { profile ->
                    val requester = remember(profile.id) {
                        FocusRequester().also { focusRequesters[profile.id.value] = it }
                    }
                    TvProfileItem(
                        profile = profile,
                        isDefault = profile.id == defaultProfileId,
                        focusRequester = requester,
                        onActivate = {
                            container.profilesHolder.selectProfile(profile.id)
                            onProfileSelected(profile)
                        },
                    )
                }
            }
        }
    }
}

/**
 * Строка профиля в списке конфигураций.
 *
 * @param profile профиль.
 * @param isDefault выбран ли профиль по умолчанию.
 * @param focusRequester запросчик фокуса элемента.
 * @param onActivate действие по «OK».
 */
@Composable
private fun TvProfileItem(
    profile: Profile,
    isDefault: Boolean,
    focusRequester: FocusRequester,
    onActivate: () -> Unit,
) {
    val tokens = zaeTokens()
    val typeLabel = androidx.compose.ui.res.stringResource(
        if (profile.tunnelType.isFullTunnel) {
            io.github.yokitoki.zae.tv.R.string.tv_type_full
        } else {
            io.github.yokitoki.zae.tv.R.string.tv_type_split
        },
    )

    TvFocusable(
        onActivate = onActivate,
        focusRequester = focusRequester,
        shape = RoundedCornerShape(tokens.radii.small),
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(tokens.spacing.large),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
        ) {
            Text(
                text = profile.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onSurface,
            )
            Text(
                text = typeLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.muted,
            )
            if (isDefault) {
                Text(
                    text = sharedStringResource(Res.string.screen_default_profile),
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
