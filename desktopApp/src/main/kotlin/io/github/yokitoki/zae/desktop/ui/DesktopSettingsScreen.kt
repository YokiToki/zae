package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.components.SettingsSwitch
import io.github.yokitoki.zae.shared.design.components.ZaeIcons
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.icon_description_back
import io.github.yokitoki.zae.shared.resources.icon_description_hide_window
import io.github.yokitoki.zae.shared.resources.icon_description_quit
import io.github.yokitoki.zae.shared.resources.screen_settings_title
import io.github.yokitoki.zae.shared.resources.setting_autostart
import io.github.yokitoki.zae.shared.resources.setting_autostart_help
import io.github.yokitoki.zae.shared.resources.setting_autostart_help_macos
import io.github.yokitoki.zae.shared.resources.setting_kill_switch
import io.github.yokitoki.zae.shared.resources.setting_kill_switch_help
import io.github.yokitoki.zae.shared.resources.setting_state_off
import io.github.yokitoki.zae.shared.resources.setting_state_on
import org.jetbrains.compose.resources.stringResource

/**
 * Экран настроек приложения на macOS.
 *
 * Настройки те же, что и на телевизоре, но пояснение к автоподключению
 * своё: на macOS приложение запускается вместе с системой, а не с
 * телевизора.
 *
 * Здесь же живут действия приложения, которые не относятся к туннелю:
 * скрыть окно и выйти. В шапке окна для них не хватает места, а на
 * macOS они и не должны быть на виду постоянно.
 *
 * @param controller контроллер настольного интерфейса.
 * @param onBack действие возврата к основному экрану.
 * @param onHideWindow действие скрытия окна.
 * @param onQuit действие выхода из приложения.
 * @param modifier модификатор макета.
 */
@Composable
fun DesktopSettingsScreen(
    controller: DesktopAppController,
    onBack: () -> Unit,
    onHideWindow: () -> Unit,
    onQuit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val settings by controller.settings.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.colors.background)
            .padding(tokens.spacing.large),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DesktopIconButton(
                icon = ZaeIcons.BACK,
                label = stringResource(Res.string.icon_description_back),
                onClick = onBack,
                tint = tokens.colors.muted,
            )

            Text(
                text = stringResource(Res.string.screen_settings_title),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onBackground,
                modifier = Modifier.padding(start = tokens.spacing.small),
            )
        }

        DesktopSettingSwitch(
            label = stringResource(Res.string.setting_kill_switch),
            help = stringResource(Res.string.setting_kill_switch_help),
            enabled = settings.killSwitch,
            onToggle = controller::setKillSwitch,
        )

        DesktopSettingSwitch(
            label = stringResource(Res.string.setting_autostart),
            help = stringResource(Res.string.setting_autostart_help) + " " +
                stringResource(Res.string.setting_autostart_help_macos),
            enabled = settings.autoConnect,
            onToggle = controller::setAutoConnect,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small),
        ) {
            DesktopIconButton(
                icon = ZaeIcons.HIDE_WINDOW,
                label = stringResource(Res.string.icon_description_hide_window),
                onClick = onHideWindow,
                tint = tokens.colors.muted,
            )

            DesktopIconButton(
                icon = ZaeIcons.QUIT,
                label = stringResource(Res.string.icon_description_quit),
                onClick = onQuit,
                tint = tokens.colors.muted,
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
 * @param onToggle вызывается с новым состоянием.
 */
@Composable
private fun DesktopSettingSwitch(
    label: String,
    help: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    SettingsSwitch(
        label = label,
        help = help,
        enabled = enabled,
        onToggle = onToggle,
    )
}
