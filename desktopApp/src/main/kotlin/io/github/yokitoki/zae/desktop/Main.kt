package io.github.yokitoki.zae.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import io.github.yokitoki.zae.desktop.ui.DesktopTunnelsScreen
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
import kotlin.math.roundToInt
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
 * Экран приложения на macOS.
 *
 * Экраны переключаются из шапки окна: подключения, туннели и настройки.
 */
private enum class DesktopScreen {
    /** Экран подключений: профили и состояние активного туннеля. */
    CONNECTIONS,

    /** Экран активных туннелей. */
    TUNNELS,

    /** Экран настроек. */
    SETTINGS,
}

/**
 * Размеры окна приложения на macOS.
 *
 * Значения взяты из прототипа: окно — узкая вертикальная колонка. Размер
 * задаётся в логических единицах, потому что на Retina физический размер
 * окна вдвое больше, и колонка получалась бы вдвое уже задуманной.
 */
internal object DesktopWindowDefaults {

    /** Ширина окна по умолчанию, в логических единицах. */
    const val WidthDp = 408

    /** Высота окна по умолчанию, в логических единицах. */
    const val HeightDp = 672

    /**
     * Минимальная ширина окна, в логических единицах.
     *
     * Узкое окно — осознанное решение: приложение живёт в трее и
     * показывается поверх других окон, поэтому не должно занимать
     * полэкрана.
     */
    const val MinWidthDp = 320

    /** Минимальная высота окна, в логических единицах. */
    const val MinHeightDp = 420
}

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
    // открывается там же, где его закрыли. Размер задан в логических
    // единицах: прототипная колонка — это 408×672 dp, а не физические
    // пиксели, иначе на Retina окно получается вдвое уже, чем задумано.
    val windowState = rememberWindowState(
        size = with(density) {
            DpSize(
                width = (geometry?.widthDp ?: DesktopWindowDefaults.WidthDp).dp,
                height = (geometry?.heightDp ?: DesktopWindowDefaults.HeightDp).dp,
            )
        },
        position = if (geometry?.xPx != null && geometry?.yPx != null) {
            // Позиция сохранена в пикселях экрана, а окно задаётся в
            // логических единицах: перевод учитывает плотность экрана,
            // иначе на Retina окно открылось бы не там, где его закрыли.
            with(density) {
                WindowPosition(geometry.xPx.toFloat().toDp(), geometry.yPx.toFloat().toDp())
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
            // Минимальный размер окна задаётся в пикселях экрана: AWT
            // работает в физических единицах.
            with(density) {
                window.minimumSize = java.awt.Dimension(
                    DesktopWindowDefaults.MinWidthDp.dp.roundToPx(),
                    DesktopWindowDefaults.MinHeightDp.dp.roundToPx(),
                )
            }
        }

        // Экран приложения: подключения, туннели или настройки. Переходы
        // между ними — из шапки окна.
        var screen by remember { mutableStateOf(DesktopScreen.CONNECTIONS) }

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

        val hideWindow = {
            saveWindowGeometry(windowState, windowStore, density)
            windowVisible.value = false
        }

        val quitApplication = {
            scope.launch {
                saveWindowGeometry(windowState, windowStore, density)
                controller.disconnectAllNow()
                SwingUtilities.invokeLater { exitApplication() }
            }
        }

        val sessions by controller.sessions.collectAsState()
        val profilesState by controller.profilesState.collectAsState()
        val uiState by controller.uiState.collectAsState()

        ZaeTheme(tokens = remember { desktopCompactTokens() }) {
            Column(modifier = Modifier.fillMaxSize()) {
                DesktopTitleBar(
                    onOpenSettings = { screen = DesktopScreen.SETTINGS },
                    onOpenPairing = { pairingVisible = true },
                    onOpenImport = { openImportDialog() },
                    onOpenTunnels = { screen = DesktopScreen.TUNNELS },
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .desktopShortcuts(
                            DesktopShortcuts(
                                onToggleConnection = { controller.toggleConnection() },
                                onDisconnectAll = { controller.disconnectAll() },
                                onHideWindow = { hideWindow() },
                                onImportProfile = { openImportDialog() },
                            ),
                        ),
                ) {
                    when (screen) {
                        DesktopScreen.CONNECTIONS -> DesktopZaeScreen(
                            controller = controller,
                            onOpenTunnels = { screen = DesktopScreen.TUNNELS },
                            onRefresh = { controller.refreshProfiles() },
                            onImportFile = { file -> controller.importProfileFromDisk(file) },
                        )

                        DesktopScreen.TUNNELS -> DesktopTunnelsScreen(
                            sessions = sessions,
                            profiles = profilesState.profiles,
                            activeSessionId = controller.activeSession(sessions, uiState)?.id,
                            onSelectSession = controller::selectSession,
                            onDisconnect = controller::disconnect,
                            onDisconnectAll = { controller.disconnectAll() },
                            onBack = { screen = DesktopScreen.CONNECTIONS },
                        )

                        DesktopScreen.SETTINGS -> DesktopSettingsScreen(
                            controller = controller,
                            onBack = { screen = DesktopScreen.CONNECTIONS },
                            onHideWindow = { hideWindow() },
                            onQuit = { quitApplication() },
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
                // Размер сохраняется в логических единицах: иначе на
                // Retina окно при каждом запуске становилось бы вдвое
                // шире — пиксели читались как логические единицы.
                widthDp = size.width.value.roundToInt(),
                heightDp = size.height.value.roundToInt(),
                // Позиция — в пикселях экрана: она физическая.
                xPx = absolute?.x?.toPx()?.toInt(),
                yPx = absolute?.y?.toPx()?.toInt(),
            ),
        )
    }
}
