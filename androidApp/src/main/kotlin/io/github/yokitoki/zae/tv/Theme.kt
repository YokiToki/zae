package io.github.yokitoki.zae.tv

import androidx.compose.runtime.Composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Тема приложения на Android TV.
 *
 * Используется `androidx.tv.material3` — проверка совместимости с
 * Compose Multiplatform выполнена в M0 (см. `openspec/project.md`).
 */
@Composable
fun ZaeTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(),
        content = content,
    )
}
