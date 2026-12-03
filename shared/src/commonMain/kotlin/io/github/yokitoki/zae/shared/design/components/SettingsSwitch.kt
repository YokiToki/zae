package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.setting_state_off
import io.github.yokitoki.zae.shared.resources.setting_state_on
import org.jetbrains.compose.resources.stringResource

/**
 * Переключатель настройки с подписью о состоянии.
 *
 * Состояние показывается не только цветом, но и текстом «Вкл.»/«Выкл.»:
 * на телевизоре нет указателя мыши, и состояние должно читаться без
 * наведения, а пользователь с нарушениями зрения не должен полагаться
 * только на цвет.
 *
 * @param label название настройки.
 * @param help пояснение к настройке; может быть пустым.
 * @param enabled включена ли настройка.
 * @param onToggle вызывается с новым состоянием.
 * @param modifier модификатор макета.
 */
@Composable
fun SettingsSwitch(
    label: String,
    help: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.small)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, shape)
            .border(1.dp, tokens.colors.border, shape)
            .clickable { onToggle(!enabled) }
            .padding(tokens.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                tokens.spacing.extraSmall,
            ),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
            )

            if (help.isNotEmpty()) {
                Text(
                    text = help,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.colors.muted,
                )
            }
        }

        Text(
            text = stringResource(
                if (enabled) {
                    Res.string.setting_state_on
                } else {
                    Res.string.setting_state_off
                },
            ),
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) tokens.colors.primary else tokens.colors.muted,
        )

        // Переключатель дублирует подпись: состояние читается и по
        // цвету, и по тексту.
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(
                    if (enabled) tokens.colors.primary else tokens.colors.control,
                    RoundedCornerShape(tokens.radii.full),
                ),
        )
    }
}
