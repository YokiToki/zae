package io.github.yokitoki.zae.shared.discovery

/**
 * Устройство ZAE, найденное в локальной сети.
 *
 * Набор данных намеренно минимальный: mDNS не аутентифицирован, поэтому
 * через него нельзя передавать ни профили, ни идентификаторы сессий.
 * Всё, что видно соседям, ограничено именем устройства, адресом и
 * версией протокола.
 *
 * @property id уникальный идентификатор экземпляра службы в сети.
 * @property displayName имя устройства, опубликованное самим устройством.
 * @property host адрес устройства в локальной сети: IP-адрес либо имя
 * хоста, если адрес ещё не разрешён.
 * @property port порт, на котором устройство принимает соединения.
 * @property protocolVersion версия протокола обнаружения.
 */
data class DiscoveredDevice(
    val id: String,
    val displayName: String,
    val host: String,
    val port: Int,
    val protocolVersion: Int,
)
