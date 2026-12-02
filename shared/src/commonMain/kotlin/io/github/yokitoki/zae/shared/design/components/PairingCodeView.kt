package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.yokitoki.zae.shared.design.zaeTokens

/**
 * Отображение кода сопряжения.
 *
 * Код показывается крупным шрифтом с разбивкой на группы по две цифры:
 * пользователь вводит этот код на другом устройстве, поэтому цифры
 * должны читаться с расстояния, а ошибки при переносе — быть заметными.
 *
 * @param code код сопряжения: шесть цифр.
 * @param modifier модификатор.
 * @param hint пояснение под кодом.
 */
@Composable
fun PairingCodeView(
    code: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.large)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, shape)
            .border(1.dp, tokens.colors.outline, shape)
            .padding(tokens.spacing.extraLarge),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Text(
            text = hint.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            code.chunked(2).forEach { group ->
                Text(
                    text = group,
                    fontSize = 44.sp,
                    lineHeight = 52.sp,
                    style = MaterialTheme.typography.displayMedium,
                    color = tokens.colors.primary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
