package io.github.yokitoki.zae.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import io.github.yokitoki.zae.desktop.tray.TrayLabels
import io.github.yokitoki.zae.desktop.tray.ZaeTrayController
import io.github.yokitoki.zae.desktop.ui.DesktopAppController
import io.github.yokitoki.zae.desktop.ui.DesktopCommandLineImport
import io.github.yokitoki.zae.desktop.ui.DesktopDataDirectory
import io.github.yokitoki.zae.desktop.ui.DesktopFilePicker
import io.github.yokitoki.zae.desktop.ui.DesktopPairingDialog
import io.github.yokitoki.zae.desktop.ui.DesktopSettingsScreen
import io.github.yokitoki.zae.desktop.ui.DesktopTitleBar
import io.github.yokitoki.zae.desktop.ui.DesktopShortcuts
import io.github.yokitoki.zae.desktop.ui.DesktopZaeScreen
import io.github.yokitoki.zae.desktop.ui.desktopCompactTokens
import io.github.yokitoki.zae.desktop.ui.desktopShortcuts
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.import_profile_hint
import org.jetbrains.compose.resources.getString
import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.db.openZaeDatabase
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.discovery.DefaultDeviceDiscovery
import io.github.yokitoki.zae.shared.discovery.JmDnsDiscoveryTransport
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.ipc.IpcCoreDriver
import io.github.yokitoki.zae.shared.ovpn.FileProfileStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import java.io.File
import javax.swing.SwingUtilities
import io.github.yokitoki.zae.desktop.resources.Res as DesktopRes
import io.github.yokitoki.zae.desktop.resources.desktop_tray_connect
import io.github.yokitoki.zae.desktop.resources.desktop_tray_disconnect
import io.github.yokitoki.zae.desktop.resources.desktop_tray_quit
import io.github.yokitoki.zae.desktop.resources.desktop_tray_show_window
import io.github.yokitoki.zae.desktop.resources.desktop_tray_tooltip_connected
import io.github.yokitoki.zae.desktop.resources.desktop_tray_tooltip_connecting
import io.github.yokitoki.zae.desktop.resources.desktop_tray_tooltip_disconnected
import io.github.yokitoki.zae.desktop.resources.desktop_tray_tooltip_error

/**
 * Точка входа приложения на macOS (Compose Desktop).
 *
 * Раскладка и способ ввода здесь свои, а состояние и правила — общие:
 * экран берёт данные из общего state holder.
 *
 * Поведение окна:
 * - размер и позиция сохраняются между запусками;
 * - закрытие окна не завершает приложение: туннели остаются управляемыми
 *   через индикатор в menu bar, поэтому «залипшего» туннеля не бывает;
 * - явный выход (меню в menu bar или кнопка в окне) сначала отключает
 *   туннели в безопасном порядке и только потом завершает процесс.
 */
fun main(args: Array<String>) {
    // Прозрачный заголовок окна настраивается до создания окна AWT:
    // иначе менеджер окон macOS уже успел применить обычный заголовок.
    applyMacTransparentTitleBar()

    application {
    val scope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    val root = remember {
        DesktopDataDirectory.resolve(
            env = System.getenv(),
            userHome = System.getProperty("user.home") ?: ".",
        )
    }

    val container = remember {
        ZaeAppContainer(
            storage = FileProfileStorage(File(root, "profiles")),
            database = openZaeDatabase(File(root, "zae.db").absolutePath),
            driver = IpcCoreDriver(),
            scope = scope,
        )
    }
    val controller = remember {
        DesktopAppController(
            container = container,
            scope = scope,
            discovery = DefaultDeviceDiscovery(JmDnsDiscoveryTransport()),
        )
    }

    // Файл конфигурации, заданный аргументом командной строки,
    // импортируется при запуске: так работает открытие `.ovpn` из
    // файлового менеджера.
    val importFromArgs = remember { DesktopCommandLineImport.parse(args) }
    LaunchedEffect(importFromArgs) {
        if (importFromArgs != null) {
            controller.importProfileFromDisk(importFromArgs)
        }
    }

    val windowStore = remember { WindowStateStore(File(root, "window.properties")) }
    val geometry = remember { windowStore.load() }
    val density = LocalDensity.current

    // Состояние окна восстанавливается из прошлого запуска: приложение
    // открывается там же, где его закрыли.
    val windowState = rememberWindowState(
        size = with(density) {
            DpSize(
                width = (geometry?.widthPx ?: DEFAULT_WIDTH_PX).toDp(),
                height = (geometry?.heightPx ?: DEFAULT_HEIGHT_PX).toDp(),
            )
        },
        position = if (geometry?.xPx != null && geometry?.yPx != null) {
            with(density) {
                WindowPosition(geometry.xPx.toDp(), geometry.yPx.toDp())
            }
        } else {
            WindowPosition(Alignment.Center)
        },
    )

    // Видимость окна: закрытие окна прячет его, но не завершает приложение.
    val windowVisible = remember { mutableStateOf(true) }

    // Индикатор в menu bar и слежение за состоянием туннелей живут вне
    // композиции окна: пока окно скрыто, индикатор продолжает работать.
    LaunchedEffect(Unit) {
        var tray: ZaeTrayController? = null
        tray = ZaeTrayController(
            onToggleConnection = { controller.toggleConnection() },
            onShowWindow = { SwingUtilities.invokeLater { windowVisible.value = true } },
            onQuit = {
                scope.launch {
                    saveWindowGeometry(windowState, windowStore, density)
                    controller.disconnectAllNow()
                    tray?.dispose()
                    SwingUtilities.invokeLater { exitApplication() }
                }
            },
        )
        tray.start(trayLabels())

        // Состояние туннеля попадает в индикатор сразу, без перезапуска
        // приложения: подписка идёт на поток сессий движка.
        scope.launch {
            controller.sessions.collect { sessions ->
                val session = sessions.firstOrNull { it.state.isActive } ?: sessions.firstOrNull()
                tray.update(
                    state = session?.state ?: TunnelState.IDLE,
                    profileName = session?.profileId?.let { controller.profileNameOf(it) },
                    labels = trayLabels(),
                )
            }
        }

        // Страховка на случай завершения процесса мимо меню (например,
        // Cmd+Q): туннели отключаются, чтобы не остаться без управления.
        Runtime.getRuntime().addShutdownHook(
            Thread {
                runBlocking {
                    withTimeoutOrNull(SHUTDOWN_TIMEOUT_MS) {
                        controller.disconnectAllNow()
                    }
                }
            },
        )
    }

    Window(
        onCloseRequest = {
            saveWindowGeometry(windowState, windowStore, density)
            windowVisible.value = false
        },
        state = windowState,
        visible = windowVisible.value,
        title = "ZAE",
    ) {
        // Прозрачный системный заголовок: содержимое окна продолжается под
        // ним, а кнопки управления окном остаются на месте. Свойство
        // дублируется в `rootPane`, иначе часть оконных менеджеров
        // игнорирует его.
        LaunchedEffect(window) {
            window.rootPane.putClientProperty("apple.awt.fullWindowContent", true)
            window.rootPane.putClientProperty("apple.awt.transparentTitleBar", true)
            window.minimumSize = java.awt.Dimension(MIN_WINDOW_WIDTH_PX, MIN_WINDOW_HEIGHT_PX)
        }

        var settingsVisible by remember { mutableStateOf(false) }

        // Сопряжение открывается поверх основного экрана: перенос
        // профилей не должен прерывать управление туннелями.
        var pairingVisible by remember { mutableStateOf(false) }

        // Импорт профиля с диска: диалог выбора файла открывается вне
        // UI-потока, а сам файл читается в контроллере.
        val openImportDialog = {
            scope.launch {
                val file = DesktopFilePicker.chooseProfileFile(
                    parent = window,
                    title = importDialogTitle(),
                )
                if (file != null) {
                    controller.importProfileFromDisk(file)
                }
            }
        }

        ZaeTheme(tokens = remember { desktopCompactTokens() }) {
            Column(modifier = Modifier.fillMaxSize()) {
                DesktopTitleBar(
                    onOpenSettings = { settingsVisible = true },
                    onOpenPairing = { pairingVisible = true },
                )

                if (settingsVisible) {
                    DesktopSettingsScreen(
                        controller = controller,
                        onBack = { settingsVisible = false },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .desktopShortcuts(
                                DesktopShortcuts(
                                    onToggleConnection = { controller.toggleConnection() },
                                    onDisconnectAll = { controller.disconnectAll() },
                                    onHideWindow = {
                                        saveWindowGeometry(windowState, windowStore, density)
                                        windowVisible.value = false
                                    },
                                    onImportProfile = { openImportDialog() },
                                ),
                            ),
                    ) {
                        DesktopZaeScreen(
                            controller = controller,
                            onHideWindow = {
                                saveWindowGeometry(windowState, windowStore, density)
                                windowVisible.value = false
                            },
                            onQuit = {
                                scope.launch {
                                    saveWindowGeometry(windowState, windowStore, density)
                                    controller.disconnectAllNow()
                                    SwingUtilities.invokeLater { exitApplication() }
                                }
                            },
                            onOpenPairing = { pairingVisible = true },
                            onOpenImport = { openImportDialog() },
                            onImportFile = { file -> controller.importProfileFromDisk(file) },
                        )
                    }
                }
            }
        }

        if (pairingVisible) {
            DesktopPairingDialog(
                controller = controller,
                onClose = { pairingVisible = false },
            )
        }
    }
    }
}

/**
 * Заголовок диалога выбора файла конфигурации.
 *
 * @return текст заголовка.
 */
private suspend fun importDialogTitle(): String = getString(Res.string.import_profile_hint)

/**
 * Включает прозрачный системный заголовок окна на macOS.
 *
 * Свойства читаются AWT при создании окна, поэтому их нужно задать
 * до `application {}`. На других платформах они просто игнорируются.
 */
private fun applyMacTransparentTitleBar() {
    if (!System.getProperty("os.name").orEmpty().startsWith("Mac")) {
        return
    }
    System.setProperty("apple.awt.transparentTitleBar", "true")
    System.setProperty("apple.awt.fullWindowContent", "true")
    System.setProperty("apple.awt.windowTitleVisible", "false")
}

/**
 * Ширина окна по умолчанию, в пикселях.
 */
private const val DEFAULT_WIDTH_PX = 408

/**
 * Высота окна по умолчанию, в пикселях.
 */
private const val DEFAULT_HEIGHT_PX = 672

/**
 * Минимальная ширина окна, в пикселях.
 *
 * Узкое окно — это осознанное решение: приложение работает в трее и
 * показывается поверх других окон, поэтому оно не должно занимать
 * полэкрана.
 */
private const val MIN_WINDOW_WIDTH_PX = 360

/**
 * Минимальная высота окна, в пикселях.
 */
private const val MIN_WINDOW_HEIGHT_PX = 480

/**
 * Предельное время остановки туннелей при завершении процесса, в
 * миллисекундах.
 */
private const val SHUTDOWN_TIMEOUT_MS = 3_000L

/**
 * Читает локализованные подписи индикатора в menu bar.
 */
private suspend fun trayLabels(): TrayLabels = TrayLabels(
    connect = getString(DesktopRes.string.desktop_tray_connect),
    disconnect = getString(DesktopRes.string.desktop_tray_disconnect),
    showWindow = getString(DesktopRes.string.desktop_tray_show_window),
    quit = getString(DesktopRes.string.desktop_tray_quit),
    tooltipDisconnected = getString(DesktopRes.string.desktop_tray_tooltip_disconnected),
    tooltipConnected = getString(DesktopRes.string.desktop_tray_tooltip_connected),
    tooltipConnecting = getString(DesktopRes.string.desktop_tray_tooltip_connecting),
    tooltipError = getString(DesktopRes.string.desktop_tray_tooltip_error),
)

/**
 * Сохраняет размер и позицию окна.
 *
 * @param windowState состояние окна.
 * @param store хранилище геометрии.
 * @param density плотность экрана: нужна для перевода единиц Compose в
 *   пиксели.
 */
private fun saveWindowGeometry(
    windowState: WindowState,
    store: WindowStateStore,
    density: Density,
) {
    val size = windowState.size
    val position = windowState.position
    val absolute = position as? WindowPosition.Absolute
    with(density) {
        store.save(
            WindowGeometry(
                widthPx = size.width.toPx().toInt(),
                heightPx = size.height.toPx().toInt(),
                xPx = absolute?.x?.toPx()?.toInt(),
                yPx = absolute?.y?.toPx()?.toInt(),
            ),
        )
    }
}
