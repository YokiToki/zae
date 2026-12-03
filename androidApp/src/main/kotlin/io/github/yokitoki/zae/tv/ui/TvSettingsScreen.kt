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
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.screen_settings_title
import io.github.yokitoki.zae.shared.resources.setting_autostart
import io.github.yokitoki.zae.shared.resources.setting_autostart_help
import io.github.yokitoki.zae.shared.resources.setting_kill_switch
import io.github.yokitoki.zae.shared.resources.setting_kill_switch_help
import io.github.yokitoki.zae.shared.resources.setting_state_off
import io.github.yokitoki.zae.shared.resources.setting_state_on
import org.jetbrains.compose.resources.stringResource as sharedStringResource

/**
 * Экран настроек на телевизоре.
 *
 * Переключатели показывают своё состояние текстом: на телевизоре нет
 * указателя мыши, и состояние должно читаться без наведения.
 *
 * @param container сборка общего кода приложения.
 * @param modifier модификатор макета.
 */
@Composable
fun TvSettingsScreen(
    container: ZaeAppContainer,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val settings by container.settingsHolder.settings.collectAsState()

    val killSwitchFocus = remember { FocusRequester() }
    val autoConnectFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { killSwitchFocus.requestFocus() }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.large),
    ) {
        Text(
            text = sharedStringResource(Res.string.screen_settings_title),
            style = MaterialTheme.typography.displayMedium,
            color = tokens.colors.onBackground,
        )

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
        ) {
            TvSettingSwitch(
                label = sharedStringResource(Res.string.setting_kill_switch),
                help = sharedStringResource(Res.string.setting_kill_switch_help),
                enabled = settings.killSwitch,
                focusRequester = killSwitchFocus,
                onToggle = { container.settingsHolder.setKillSwitch(it) },
            )

            TvSettingSwitch(
                label = sharedStringResource(Res.string.setting_autostart),
                help = sharedStringResource(Res.string.setting_autostart_help),
                enabled = settings.autoConnect,
                focusRequester = autoConnectFocus,
                onToggle = { container.settingsHolder.setAutoConnect(it) },
            )
        }
    }
}

/**
 * Переключатель настройки с подписью о состоянии.
 *
 * @param label название настройки.
 * @param help пояснение к настройке.
 * @param enabled включена ли настройка.
 * @param focusRequester запросчик фокуса элемента.
 * @param onToggle вызывается с новым состоянием.
 */
@Composable
private fun TvSettingSwitch(
    label: String,
    help: String,
    enabled: Boolean,
    focusRequester: FocusRequester,
    onToggle: (Boolean) -> Unit,
) {
    val tokens = zaeTokens()

    TvFocusable(
        onActivate = { onToggle(!enabled) },
        focusRequester = focusRequester,
        shape = RoundedCornerShape(tokens.radii.small),
    ) { focused ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(tokens.spacing.large),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.large),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleLarge,
                    color = tokens.colors.onSurface,
                )
                Text(
                    text = help,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.muted,
                )
            }

            Text(
                text = sharedStringResource(
                    if (enabled) {
                        Res.string.setting_state_on
                    } else {
                        Res.string.setting_state_off
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                color = if (enabled) tokens.colors.primary else tokens.colors.muted,
            )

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
