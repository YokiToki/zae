package io.github.yokitoki.zae.desktop

import androidx.compose.runtime.remember
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.db.ZaeDatabase
import io.github.yokitoki.zae.shared.ipc.IpcCoreDriver
import io.github.yokitoki.zae.shared.ovpn.FileProfileStorage
import io.github.yokitoki.zae.shared.ui.screens.ZaeHomeScreen
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.io.File

/**
 * Точка входа приложения на macOS (Compose Desktop).
 *
 * Раскладка и способ ввода здесь свои, а состояние и правила — общие:
 * экран берёт данные из общего state holder.
 */
fun main() = application {
    val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default,
    )
    val root = File(System.getProperty("user.home"), ".zae").also { it.mkdirs() }

    val driver = JdbcSqliteDriver("jdbc:sqlite:${File(root, "zae.db").absolutePath}")
    val database = ZaeDatabase(driver)
    val container = ZaeAppContainer(
        storage = FileProfileStorage(File(root, "profiles")),
        database = database,
        driver = IpcCoreDriver(),
        scope = scope,
    )

    Window(
        onCloseRequest = ::exitApplication,
        title = "ZAE",
    ) {
        ZaeTheme(tokens = remember { desktopZaeTokens() }) {
            ZaeHomeScreen(container = container)
        }
    }
}
