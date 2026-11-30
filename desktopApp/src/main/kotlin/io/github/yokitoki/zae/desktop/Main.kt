package io.github.yokitoki.zae.desktop

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.yokitoki.zae.shared.ZaeApp

/**
 * Точка входа приложения на macOS (Compose Desktop).
 */
fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "ZAE",
    ) {
        ZaeApp()
    }
}
