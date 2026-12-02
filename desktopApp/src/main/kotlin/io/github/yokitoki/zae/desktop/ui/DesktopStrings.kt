package io.github.yokitoki.zae.desktop.ui

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import io.github.yokitoki.zae.desktop.resources.Res
import io.github.yokitoki.zae.desktop.resources.desktop_action_connect
import io.github.yokitoki.zae.desktop.resources.desktop_action_disconnect
import io.github.yokitoki.zae.desktop.resources.desktop_action_disconnect_all
import io.github.yokitoki.zae.desktop.resources.desktop_action_hide_window
import io.github.yokitoki.zae.desktop.resources.desktop_action_quit
import io.github.yokitoki.zae.desktop.resources.desktop_action_refresh
import io.github.yokitoki.zae.desktop.resources.desktop_app_title
import io.github.yokitoki.zae.desktop.resources.desktop_diagnostics_dns
import io.github.yokitoki.zae.desktop.resources.desktop_diagnostics_interface
import io.github.yokitoki.zae.desktop.resources.desktop_diagnostics_mtu
import io.github.yokitoki.zae.desktop.resources.desktop_label_active
import io.github.yokitoki.zae.desktop.resources.desktop_label_full_tunnel
import io.github.yokitoki.zae.desktop.resources.desktop_label_no_traffic
import io.github.yokitoki.zae.desktop.resources.desktop_label_split_tunnel
import io.github.yokitoki.zae.desktop.resources.desktop_section_empty_profiles
import io.github.yokitoki.zae.desktop.resources.desktop_section_empty_tunnels
import io.github.yokitoki.zae.desktop.resources.desktop_section_profiles
import io.github.yokitoki.zae.desktop.resources.desktop_section_tunnels
import io.github.yokitoki.zae.desktop.resources.desktop_state_authenticating
import io.github.yokitoki.zae.desktop.resources.desktop_state_connected
import io.github.yokitoki.zae.desktop.resources.desktop_state_connecting
import io.github.yokitoki.zae.desktop.resources.desktop_state_disconnecting
import io.github.yokitoki.zae.desktop.resources.desktop_state_error
import io.github.yokitoki.zae.desktop.resources.desktop_state_idle
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_connect
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_disconnect
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_disconnect_all
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_disconnect_session
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_hide_window
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_profile_connect
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_quit
import io.github.yokitoki.zae.desktop.resources.desktop_tooltip_refresh
import io.github.yokitoki.zae.shared.domain.TunnelState

/**
 * Строки интерфейса macOS.
 *
 * Ресурсы `:shared` недоступны из платформенного модуля: сгенерированный
 * класс `Res` в общем модуле внутренний, поэтому строки живут в
 * локальных ресурсах `:desktopApp`.
 *
 * Обращения собраны в одном месте: так видно, какие тексты нужны
 * платформе, и их легко сверить с общими ресурсами при их публикации.
 */
object DesktopStrings {

    /** Название приложения. */
    @Composable
    fun appTitle(): String = stringResource(Res.string.desktop_app_title)

    /** Подпись действия подключения. */
    @Composable
    fun connect(): String = stringResource(Res.string.desktop_action_connect)

    /** Подпись действия отключения. */
    @Composable
    fun disconnect(): String = stringResource(Res.string.desktop_action_disconnect)

    /** Подпись действия «отключить все». */
    @Composable
    fun disconnectAll(): String = stringResource(Res.string.desktop_action_disconnect_all)

    /** Подпись действия обновления списка профилей. */
    @Composable
    fun refresh(): String = stringResource(Res.string.desktop_action_refresh)

    /** Подпись действия «скрыть окно». */
    @Composable
    fun hideWindow(): String = stringResource(Res.string.desktop_action_hide_window)

    /** Подпись действия выхода. */
    @Composable
    fun quit(): String = stringResource(Res.string.desktop_action_quit)

    /** Заголовок списка профилей. */
    @Composable
    fun sectionProfiles(): String = stringResource(Res.string.desktop_section_profiles)

    /** Заголовок списка туннелей. */
    @Composable
    fun sectionTunnels(): String = stringResource(Res.string.desktop_section_tunnels)

    /** Подсказка пустого списка профилей. */
    @Composable
    fun emptyProfiles(): String = stringResource(Res.string.desktop_section_empty_profiles)

    /** Подсказка пустого списка туннелей. */
    @Composable
    fun emptyTunnels(): String = stringResource(Res.string.desktop_section_empty_tunnels)

    /** Подсказка основного действия. */
    @Composable
    fun tooltipConnect(): String = stringResource(Res.string.desktop_tooltip_connect)

    /** Подсказка действия отключения активного туннеля. */
    @Composable
    fun tooltipDisconnect(): String = stringResource(Res.string.desktop_tooltip_disconnect)

    /** Подсказка действия «отключить все». */
    @Composable
    fun tooltipDisconnectAll(): String = stringResource(Res.string.desktop_tooltip_disconnect_all)

    /** Подсказка действия обновления. */
    @Composable
    fun tooltipRefresh(): String = stringResource(Res.string.desktop_tooltip_refresh)

    /** Подсказка действия «скрыть окно». */
    @Composable
    fun tooltipHideWindow(): String = stringResource(Res.string.desktop_tooltip_hide_window)

    /** Подсказка действия выхода. */
    @Composable
    fun tooltipQuit(): String = stringResource(Res.string.desktop_tooltip_quit)

    /** Подсказка кнопки подключения профиля. */
    @Composable
    fun tooltipProfileConnect(): String = stringResource(Res.string.desktop_tooltip_profile_connect)

    /** Подсказка кнопки отключения туннеля. */
    @Composable
    fun tooltipDisconnectSession(): String =
        stringResource(Res.string.desktop_tooltip_disconnect_session)

    /** Метка активного туннеля. */
    @Composable
    fun labelActive(): String = stringResource(Res.string.desktop_label_active)

    /** Название типа туннеля. */
    @Composable
    fun labelFullTunnel(): String = stringResource(Res.string.desktop_label_full_tunnel)

    /** Название типа туннеля. */
    @Composable
    fun labelSplitTunnel(): String = stringResource(Res.string.desktop_label_split_tunnel)

    /** Подпись счётчиков трафика без данных. */
    @Composable
    fun labelNoTraffic(): String = stringResource(Res.string.desktop_label_no_traffic)

    /** Подпись параметра «интерфейс туннеля». */
    @Composable
    fun diagnosticsInterface(): String = stringResource(Res.string.desktop_diagnostics_interface)

    /** Подпись параметра «MTU». */
    @Composable
    fun diagnosticsMtu(): String = stringResource(Res.string.desktop_diagnostics_mtu)

    /** Подпись параметра «DNS». */
    @Composable
    fun diagnosticsDns(): String = stringResource(Res.string.desktop_diagnostics_dns)

    /** Локализованное название состояния туннеля. */
    @Composable
    fun stateLabel(state: TunnelState): String = stringResource(
        when (state) {
            TunnelState.IDLE -> Res.string.desktop_state_idle
            TunnelState.CONNECTING -> Res.string.desktop_state_connecting
            TunnelState.AUTHENTICATING -> Res.string.desktop_state_authenticating
            TunnelState.CONNECTED -> Res.string.desktop_state_connected
            TunnelState.DISCONNECTING -> Res.string.desktop_state_disconnecting
            TunnelState.ERROR -> Res.string.desktop_state_error
        },
    )
}
