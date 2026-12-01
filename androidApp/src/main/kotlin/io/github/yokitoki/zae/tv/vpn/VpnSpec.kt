package io.github.yokitoki.zae.tv.vpn

/**
 * Параметры тун-интерфейса, вычисленные из профиля `.ovpn`.
 *
 * Формируются из профиля до вызова [ZaeVpnService.startTunnel]: системный
 * VPN на Android требует, чтобы адреса, маршруты и DNS были заданы
 * приложением, а не ядром.
 */
data class VpnSpec(
    /** Имя сессии, отображается в настройках системы. */
    val sessionName: String,
    /** Адрес тун-интерфейса, например `10.8.0.2`. */
    val address: String,
    /** Длина префикса адреса, например `24`. */
    val prefixLength: Int,
    /** MTU тун-интерфейса. */
    val mtu: Int,
    /** DNS-серверы, которые нужно применить системно. */
    val dnsServers: List<String> = emptyList(),
    /** Маршруты: сеть и длина префикса. */
    val routes: List<Pair<String, Int>> = emptyList(),
    /** Разрешён ли доступ к локальной сети мимо туннеля. */
    val allowLocalLanAccess: Boolean = false,
)
