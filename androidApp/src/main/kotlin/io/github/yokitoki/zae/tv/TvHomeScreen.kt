package io.github.yokitoki.zae.tv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.Text

/**
 * Заглушка TV-экрана: проверяет, что API `androidx.tv.material3` доступен
 * и компилируется вместе с Compose Multiplatform 1.12.2.
 *
 * Реальный экран с круглой кнопкой и анимациями — этап M4.
 */
@Composable
fun TvHomeScreen(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "ZAE")
        Button(onClick = {}) {
            Text(text = "Подключиться")
        }
    }
}
