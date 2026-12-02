package io.github.yokitoki.zae.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.tvZaeTokens
import io.github.yokitoki.zae.shared.db.ZaeDatabase
import io.github.yokitoki.zae.shared.ovpn.FileProfileStorage
import io.github.yokitoki.zae.shared.ui.screens.ZaeHomeScreen
import io.github.yokitoki.zae.tv.engine.AndroidCoreDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Точка входа приложения на Android TV.
 *
 * Экран общий (модуль `shared`): платформенная часть отвечает только за
 * создание ядра, хранилища и раскладку.
 */
class MainActivity : ComponentActivity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = File(filesDir, "zae").also { it.mkdirs() }
        val container = ZaeAppContainer(
            storage = FileProfileStorage(File(root, "profiles")),
            database = ZaeDatabase(
                AndroidSqliteDriver(ZaeDatabase.Schema, applicationContext, "zae.db"),
            ),
            driver = AndroidCoreDriver(),
            scope = scope,
        )

        setContent {
            ZaeTvTheme {
                ZaeTheme(tokens = remember { tvZaeTokens() }) {
                    ZaeHomeScreen(container = container)
                }
            }
        }
    }
}
