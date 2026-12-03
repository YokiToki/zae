package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.dialog_cancel_action
import org.jetbrains.compose.resources.stringResource

/**
 * Модальное окно подтверждения необратимого действия.
 *
 * Действие без подтверждения отменить нельзя: отзыв доступа к передаче
 * профилей разрывает сопряжение, и устройство придётся сопрягать заново.
 *
 * @param title заголовок окна.
 * @param text пояснение, что именно произойдёт.
 * @param confirmLabel надпись на кнопке подтверждения.
 * @param onConfirm действие подтверждения.
 * @param onDismiss действие отмены.
 */
@Composable
fun DesktopConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = zaeTokens()

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(min = 320.dp)
                .background(tokens.colors.surface, RoundedCornerShape(tokens.radii.large))
                .padding(tokens.spacing.large),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onSurface,
            )

            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.muted,
                textAlign = TextAlign.Start,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(Res.string.dialog_cancel_action),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                TextButton(onClick = onConfirm) {
                    Text(
                        text = confirmLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = tokens.colors.danger,
                    )
                }
            }
        }
    }
}
