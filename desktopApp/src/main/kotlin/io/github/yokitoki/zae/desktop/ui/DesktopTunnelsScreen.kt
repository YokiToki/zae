package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.components.StateIndicator
import io.github.yokitoki.zae.shared.design.components.ZaeIcons
import io.github.yokitoki.zae.shared.design.components.ZaeIconImage
import io.github.yokitoki.zae.shared.design.components.formatBytes
import io.github.yokitoki.zae.shared.design.components.trafficUnits
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelSession
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.icon_description_back
import io.github.yokitoki.zae.shared.resources.icon_description_disconnect
import io.github.yokitoki.zae.shared.resources.icon_description_disconnect_all
import org.jetbrains.compose.resources.stringResource

/**
 * Экран активных туннелей на macOS.
 *
 * Экран вынесен из главного: пока туннель один, список на главном экране
 * только занимает место, а на macOS туннелей может быть два — полный и
 * раздельный работают одновременно.
 *
 * @param sessions сессии туннелей.
 * @param profiles профили: по ним определяется имя туннеля.
 * @param activeSessionId активная сессия.
 * @param onSelectSession выбор активного туннеля.
 * @param onDisconnect отключение туннеля.
 * @param onDisconnectAll отключение всех туннелей.
 * @param onBack возврат к экрану подключений.
 * @param modifier модификатор макета.
 */
@Composable
internal fun DesktopTunnelsScreen(
    sessions: List<TunnelSession>,
    profiles: List<Profile>,
    activeSessionId: SessionId?,
    onSelectSession: (SessionId?) -> Unit,
    onDisconnect: (SessionId) -> Unit,
    onDisconnectAll: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.colors.background)
            .padding(tokens.spacing.medium),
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
                text = DesktopStrings.sectionTunnels(),
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onBackground,
                modifier = Modifier.padding(start = tokens.spacing.small),
            )

            Spacer(modifier = Modifier.weight(1f))

            DesktopIconButton(
                icon = ZaeIcons.DISCONNECT_ALL,
                label = stringResource(Res.string.icon_description_disconnect_all),
                onClick = onDisconnectAll,
                enabled = sessions.isNotEmpty(),
                tint = tokens.colors.muted,
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
        ) {
            DesktopTunnelsColumn(
                sessions = sessions,
                profiles = profiles,
                activeSessionId = activeSessionId,
                onSelectSession = onSelectSession,
                onDisconnect = onDisconnect,
            )
        }
    }
}

/**
 * Список работающих туннелей.
 *
 * Список показывает все сессии: полный туннель и раздельные работают
 * одновременно, а пользователь переключает активный туннель щелчком.
 */
@Composable
internal fun DesktopTunnelsColumn(
    sessions: List<TunnelSession>,
    profiles: List<Profile>,
    activeSessionId: SessionId?,
    onSelectSession: (SessionId?) -> Unit,
    onDisconnect: (SessionId) -> Unit,
) {
    val tokens = zaeTokens()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
    ) {
        if (sessions.isEmpty()) {
            EmptyHint(DesktopStrings.emptyTunnels())
        }

        sessions.forEach { session ->
            val profileName = profiles.firstOrNull { it.id == session.profileId }?.name
                ?: session.profileId.value
            TunnelRow(
                session = session,
                profileName = profileName,
                active = session.id == activeSessionId,
                onSelect = { onSelectSession(session.id) },
                onDisconnect = { onDisconnect(session.id) },
            )
        }
    }
}

/**
 * Строка туннеля: имя профиля, состояние и трафик.
 */
@Composable
private fun TunnelRow(
    session: TunnelSession,
    profileName: String,
    active: Boolean,
    onSelect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.medium)
    val units = trafficUnits()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, shape)
            .border(
                width = if (active) 2.dp else 1.dp,
                color = if (active) tokens.colors.primary else tokens.colors.border,
                shape = shape,
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = tokens.spacing.medium, vertical = tokens.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small),
    ) {
        StateIndicator(state = session.state)

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
            ) {
                Text(
                    text = profileName,
                    style = MaterialTheme.typography.titleMedium,
                    color = tokens.colors.onSurface,
                    maxLines = 1,
                )
                if (active) {
                    Text(
                        text = DesktopStrings.labelActive(),
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.colors.primary,
                    )
                }
            }
            Text(
                text = DesktopStrings.stateLabel(session.state) + " · " + trafficLabel(session, units),
                style = MaterialTheme.typography.labelSmall,
                color = tokens.colors.muted,
                maxLines = 1,
            )
        }

        DesktopIconButton(
            icon = ZaeIcons.DISCONNECT,
            label = stringResource(Res.string.icon_description_disconnect),
            onClick = onDisconnect,
            tint = tokens.colors.muted,
        )
    }
}

/**
 * Текст счётчиков трафика сессии.
 */
@Composable
private fun trafficLabel(
    session: TunnelSession,
    units: io.github.yokitoki.zae.shared.design.components.TrafficUnits,
): String = if (session.stats.bytesIn == 0L && session.stats.bytesOut == 0L) {
    DesktopStrings.labelNoTraffic()
} else {
    "${formatBytes(session.stats.bytesIn, units)} ↓ " +
        "${formatBytes(session.stats.bytesOut, units)} ↑"
}
