package io.github.yokitoki.zae.tv

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.tvZaeTokens
import io.github.yokitoki.zae.shared.db.ZaeDatabase
import io.github.yokitoki.zae.shared.discovery.DefaultDeviceDiscovery
import io.github.yokitoki.zae.shared.discovery.NsdDiscoveryTransport
import io.github.yokitoki.zae.shared.ovpn.FileProfileStorage
import io.github.yokitoki.zae.tv.ui.TvApp
import io.github.yokitoki.zae.tv.engine.AndroidCoreDriver
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Точка входа приложения на Android TV.
 *
 * Экран телевизорный и живёт в платформенном модуле: у него свои правила
 * навигации, свой фокус и своя экранная клавиатура. Общий код отдаёт
 * приложению состояние и правила подключения, платформенный — способ
 * показать их на телевизоре.
 */
class MainActivity : ComponentActivity() {

    private val scope = CoroutineScope(
        SupervisorJob() +
            Dispatchers.Default +
            // Ошибки фоновых задач не должны ронять приложение: например,
            // второе подключение отклоняется типизированной ошибкой, и
            // пользователь должен увидеть сообщение, а не падение.
            CoroutineExceptionHandler { _, error ->
                Log.e(TAG, "Ошибка в фоновой задаче: ${error.message}", error)
            },
    )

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
        ZaeAppHolder.set(container)

        // Обнаружение соседних устройств создаётся один раз на процесс:
        // поиск включается и выключается вместе с экраном сопряжения, а
        // сама служба mDNS живёт, пока открыто приложение.
        val discovery = DefaultDeviceDiscovery(
            NsdDiscoveryTransport(applicationContext),
        )

        setContent {
            ZaeTvTheme {
                ZaeTheme(tokens = remember { tvZaeTokens() }) {
                    TvApp(container = container, discovery = discovery)
                }
            }
        }
    }

    private companion object {
        /** Тег журнала приложения. */
        const val TAG = "ZaeTv"
    }
}
