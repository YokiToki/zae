package io.github.yokitoki.zae.desktop.tray

import io.github.yokitoki.zae.shared.domain.TunnelState
import java.awt.Color
import java.awt.Image
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.SystemTray
import java.awt.image.BufferedImage
import javax.swing.SwingUtilities

/**
 * Подписи индикатора в menu bar.
 *
 * Тексты передаются из интерфейса Compose: так индикатор использует те же
 * локализованные строки, что и окно, и не зависит от контекста ресурсов
 * AWT.
 *
 * @property connect подпись действия подключения.
 * @property disconnect подпись действия отключения.
 * @property showWindow подпись показа окна.
 * @property quit подпись завершения приложения.
 * @property tooltipDisconnected подсказка при отключённом туннеле.
 * @property tooltipConnected подсказка при подключённом туннеле.
 * @property tooltipConnecting подсказка при подключении.
 * @property tooltipError подсказка при ошибке.
 */
data class TrayLabels(
    val connect: String,
    val disconnect: String,
    val showWindow: String,
    val quit: String,
    val tooltipDisconnected: String,
    val tooltipConnected: String,
    val tooltipConnecting: String,
    val tooltipError: String,
)

/**
 * Индикатор ZAE в menu bar macOS.
 *
 * Реализован на AWT (`java.awt.SystemTray`): Compose Desktop не умеет
 * системный трей, а AWT на macOS рисует индикатор в меню справа.
 *
 * Класс ничего не знает о правилах туннелей: он получает готовые
 * подписи и состояние, а действия вызывает через переданные обработчики.
 * Индикатор обновляется на лету, поэтому перезапуск приложения для смены
 * состояния не нужен.
 *
 * @property onToggleConnection действие «подключить/отключить».
 * @property onShowWindow действие «показать окно».
 * @property onQuit действие «выйти».
 */
class ZaeTrayController(
    private val onToggleConnection: () -> Unit,
    private val onShowWindow: () -> Unit,
    private val onQuit: () -> Unit,
) {

    private var trayIcon: java.awt.TrayIcon? = null
    private var toggleItem: MenuItem? = null

    /** Признак того, что система поддерживает tray-иконку. */
    val isSupported: Boolean
        get() = try {
            SystemTray.isSupported()
        } catch (error: Throwable) {
            false
        }

    /**
     * Создаёт индикатор в menu bar.
     *
     * @param labels подписи пунктов меню и подсказки.
     */
    fun start(labels: TrayLabels) {
        if (!isSupported) {
            println("ZAE: menu bar не поддерживается системой, индикатор не создан")
            return
        }
        SwingUtilities.invokeLater {
            try {
                val tray = SystemTray.getSystemTray()

                val menu = PopupMenu()
                val toggle = MenuItem(labels.connect)
                toggle.addActionListener { onToggleConnection() }
                menu.add(toggle)
                menu.addSeparator()

                val show = MenuItem(labels.showWindow)
                show.addActionListener { onShowWindow() }
                menu.add(show)
                menu.addSeparator()

                val quit = MenuItem(labels.quit)
                quit.addActionListener { onQuit() }
                menu.add(quit)

                val icon = java.awt.TrayIcon(iconImage(TunnelState.IDLE), labels.tooltipDisconnected, menu)
                icon.isImageAutoSize = true
                tray.add(icon)

                trayIcon = icon
                toggleItem = toggle
                println("ZAE: индикатор в menu bar создан")
            } catch (error: Throwable) {
                // В headless-окружении или без доступа к меню индикатор
                // не создаётся: приложение продолжает работать в окне.
                trayIcon = null
                toggleItem = null
                println("ZAE: индикатор в menu bar не создан: ${error.message}")
            }
        }
    }

    /**
     * Обновляет индикатор: цвет, подсказку и подпись действия.
     *
     * @param state состояние туннеля.
     * @param profileName имя профиля активного туннеля.
     * @param labels подписи пунктов меню и подсказки.
     */
    fun update(
        state: TunnelState,
        profileName: String?,
        labels: TrayLabels,
    ) {
        val icon = trayIcon ?: return
        val tooltip = when (state) {
            TunnelState.CONNECTED -> labels.tooltipConnected.format(profileName.orEmpty())
            TunnelState.CONNECTING,
            TunnelState.AUTHENTICATING,
            TunnelState.DISCONNECTING,
            -> labels.tooltipConnecting
            TunnelState.ERROR -> labels.tooltipError
            TunnelState.IDLE -> labels.tooltipDisconnected
        }
        SwingUtilities.invokeLater {
            icon.image = iconImage(state)
            icon.toolTip = tooltip
            toggleItem?.label = if (state.isActive) labels.disconnect else labels.connect
        }
    }

    /**
     * Убирает индикатор из меню.
     */
    fun dispose() {
        val icon = trayIcon ?: return
        SwingUtilities.invokeLater {
            runCatching { SystemTray.getSystemTray().remove(icon) }
            trayIcon = null
            toggleItem = null
        }
    }

    /**
     * Рисует значок индикатора для состояния туннеля.
     *
     * Значок рисуется кодом, а не берётся из файла: приложение остаётся
     * единым исполняемым файлом, а цвет всегда соответствует состоянию.
     */
    private fun iconImage(state: TunnelState): Image {
        val size = 16
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            graphics.setRenderingHint(
                java.awt.RenderingHints.KEY_ANTIALIASING,
                java.awt.RenderingHints.VALUE_ANTIALIAS_ON,
            )
            graphics.color = stateColor(state)
            graphics.fillOval(2, 2, size - 4, size - 4)
            graphics.color = Color.WHITE
            graphics.fillOval(6, 6, 4, 4)
        } finally {
            graphics.dispose()
        }
        return image
    }

    /**
     * Цвет значка для состояния туннеля.
     */
    private fun stateColor(state: TunnelState): Color = when (state) {
        TunnelState.CONNECTED -> Color(0x1E, 0x7A, 0x45)
        TunnelState.CONNECTING,
        TunnelState.AUTHENTICATING,
        TunnelState.DISCONNECTING,
        -> Color(0x9A, 0x63, 0x00)
        TunnelState.ERROR -> Color(0xBA, 0x1A, 0x1A)
        TunnelState.IDLE -> Color(0x6B, 0x72, 0x80)
    }
}
