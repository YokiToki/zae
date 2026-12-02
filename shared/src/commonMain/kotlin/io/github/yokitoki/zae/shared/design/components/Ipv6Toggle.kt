package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.TunnelType
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.profile_ipv6_allowed
import io.github.yokitoki.zae.shared.resources.profile_ipv6_blocked
import io.github.yokitoki.zae.shared.resources.profile_ipv6_full_tunnel_hint
import io.github.yokitoki.zae.shared.resources.profile_ipv6_hint
import org.jetbrains.compose.resources.stringResource

/**
 * Переключатель IPv6 для профиля.
 *
 * Общий компонент: одинаково выглядит на Android TV и на macOS.
 *
 * Переключатель показывается только для раздельного туннеля. В полном
 * туннеле IPv6 блокируется политикой безопасности, поэтому вместо
 * переключателя показывается пояснение: так пользователь понимает, что
 * IPv6 не отключён по ошибке.
 *
 * @param tunnelType тип туннеля профиля.
 * @param allowed разрешён ли IPv6 в профиле.
 * @param onAllowedChange обработчик изменения состояния переключателя.
 * @param modifier модификатор макета.
 */
@Composable
fun Ipv6Toggle(
    tunnelType: TunnelType,
    allowed: Boolean,
    onAllowedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()
    val isFullTunnel = tunnelType == TunnelType.FULL

    val stateLabel = if (allowed) {
        stringResource(Res.string.profile_ipv6_allowed)
    } else {
        stringResource(Res.string.profile_ipv6_blocked)
    }

    val hint = if (isFullTunnel) {
        stringResource(Res.string.profile_ipv6_full_tunnel_hint)
    } else {
        stringResource(Res.string.profile_ipv6_hint)
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
        ) {
            Text(
                text = stateLabel,
                style = MaterialTheme.typography.labelLarge,
                color = tokens.colors.onSurface,
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.colors.onSurfaceVariant,
            )
        }

        if (!isFullTunnel) {
            Switch(
                checked = allowed,
                onCheckedChange = onAllowedChange,
            )
        }
    }
}
