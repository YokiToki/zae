package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.TunnelType
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.tunnel_type_full
import io.github.yokitoki.zae.shared.resources.tunnel_type_split
import org.jetbrains.compose.resources.stringResource

/**
 * Карточка профиля.
 *
 * Общий компонент: одинаково выглядит на Android TV и на macOS. Отличие
 * платформ — только в раскладке вокруг карточки.
 *
 * @param profile профиль подключения.
 * @param selected выбрана ли карточка (фокус на TV).
 * @param onClick обработчик нажатия.
 */
@Composable
fun ProfileCard(
    profile: Profile,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.medium)

    // Фокус виден явно: на телевизоре нет курсора, и выбранный элемент
    // узнаётся только по обводке.
    var focused by remember { mutableStateOf(false) }
    val highlighted = selected || focused

    Row(
        modifier = modifier
            .width(tokens.sizes.profileCardWidth)
            .background(tokens.colors.surface, shape)
            .border(
                width = if (highlighted) 3.dp else 1.dp,
                color = if (highlighted) tokens.colors.primary else tokens.colors.outline,
                shape = shape,
            )
            .onFocusChanged { focused = it.isFocused }
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(tokens.spacing.large),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
        ) {
            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = profile.metadata.remotes.firstOrNull()?.let { "${it.host}:${it.port}" }
                    ?: "Адрес не указан",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        TunnelTypeBadge(profile.tunnelType)
    }
}

/**
 * Метка типа туннеля.
 */
@Composable
fun TunnelTypeBadge(
    tunnelType: TunnelType,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()
    val label = if (tunnelType == TunnelType.FULL) {
        stringResource(Res.string.tunnel_type_full)
    } else {
        stringResource(Res.string.tunnel_type_split)
    }
    val shape = RoundedCornerShape(tokens.radii.full)

    Text(
        text = label,
        modifier = modifier
            .background(tokens.colors.primaryContainer, shape)
            .padding(
                horizontal = tokens.spacing.medium,
                vertical = tokens.spacing.extraSmall,
            ),
        style = MaterialTheme.typography.labelSmall,
        color = tokens.colors.onPrimaryContainer,
    )
}
