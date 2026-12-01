package io.github.yokitoki.zae.tv.vpn

import org.json.JSONArray
import org.json.JSONObject

/**
 * Конфигурация туннеля, разобранная ядром OpenVPN 3 Core.
 *
 * Ядро получает и разбирает push-опции сервера, платформенный адаптер
 * применяет полученные настройки к операционной системе. Этот класс —
 * форма, в которой разобранная конфигурация приходит из нативного слоя
 * в Kotlin: JSON, собранный ядром.
 *
 * Push-опции никогда не записываются обратно в файл `.ovpn`: исходный
 * профиль остаётся неизменным, а эффективная конфигурация живёт отдельно.
 */
data class TunnelConfiguration(
    /** Имя сессии, под которым туннель виден в системе. */
    val sessionName: String,
    /** MTU тун-интерфейса; 0 — ядро не определило. */
    val mtu: Int,
    /** Адрес сервера OpenVPN. */
    val remoteAddress: String,
    /** Сервер перенаправляет весь трафик в туннель. */
    val rerouteGateway: Boolean,
    /** Ядро запретило IPv4 в туннеле. */
    val blockIPv4: Boolean,
    /** Ядро запретило IPv6 в туннеле. */
    val blockIPv6: Boolean,
    /** Ядро запретило DNS вне туннеля. */
    val blockOutsideDns: Boolean,
    /** Локальная сеть остаётся вне туннеля. */
    val allowLocalLanAccess: Boolean,
    /** Адреса тун-интерфейса. */
    val addresses: List<Address>,
    /** Маршруты, которые нужно установить. */
    val routes: List<Route>,
    /** Маршруты, которые нужно исключить из туннеля. */
    val excludedRoutes: List<Route>,
    /** DNS-серверы в порядке приоритета. */
    val dnsServers: List<DnsServer>,
    /** Домены поиска. */
    val searchDomains: List<String>,
) {

    /** Адрес тун-интерфейса, выданный сервером. */
    data class Address(
        val address: String,
        val prefixLength: Int,
        val gateway: String,
        val ipv6: Boolean,
    )

    /** Маршрут, который нужно установить или исключить. */
    data class Route(
        val address: String,
        val prefixLength: Int,
        val metric: Int,
        val ipv6: Boolean,
    )

    /** DNS-сервер, объявленный сервером. */
    data class DnsServer(
        val address: String,
        val port: Int,
        val ipv6: Boolean,
    )

    /** Человекочитаемое описание конфигурации — для журнала и диагностики. */
    fun describe(): String = buildString {
        append("session=").append(sessionName)
        append(" mtu=").append(mtu)
        if (remoteAddress.isNotEmpty()) {
            append(" remote=").append(remoteAddress)
        }
        append(" rerouteGateway=").append(rerouteGateway)
        append(" blockIPv4=").append(blockIPv4)
        append(" blockIPv6=").append(blockIPv6)
        append(" blockOutsideDns=").append(blockOutsideDns)
        append(" localLan=").append(if (allowLocalLanAccess) "outside" else "inside")
        append(" addresses=[")
        append(
            addresses.joinToString(" ") {
                "${it.address}/${it.prefixLength}" +
                    (if (it.ipv6) " [IPv6]" else "")
            },
        )
        append("] routes=[")
        append(routes.joinToString(" ") { "${it.address}/${it.prefixLength}" })
        append("] excludedRoutes=[")
        append(excludedRoutes.joinToString(" ") { "${it.address}/${it.prefixLength}" })
        append("] dns=[")
        append(dnsServers.joinToString(" ") { it.address })
        append("]")
        if (searchDomains.isNotEmpty()) {
            append(" searchDomains=[").append(searchDomains.joinToString(" ")).append("]")
        }
    }

    companion object {

        /**
         * Разбирает конфигурацию, собранную ядром.
         *
         * @throws IllegalArgumentException если структура не соответствует
         *   ожидаемой: лучше явная ошибка, чем молчаливое подключение с
         *   неверными маршрутами.
         */
        fun parse(json: String): TunnelConfiguration {
            val root = JSONObject(json)
            return TunnelConfiguration(
                sessionName = root.optString("sessionName"),
                mtu = root.optInt("mtu"),
                remoteAddress = root.optString("remoteAddress"),
                rerouteGateway = root.optBoolean("rerouteGateway"),
                blockIPv4 = root.optBoolean("blockIPv4"),
                blockIPv6 = root.optBoolean("blockIPv6"),
                blockOutsideDns = root.optBoolean("blockOutsideDns"),
                allowLocalLanAccess = root.optBoolean("allowLocalLanAccess"),
                addresses = root.optJSONArray("addresses").mapObjects { item ->
                    Address(
                        address = item.optString("address"),
                        prefixLength = item.optInt("prefixLength"),
                        gateway = item.optString("gateway"),
                        ipv6 = item.optBoolean("ipv6"),
                    )
                },
                routes = root.optJSONArray("routes").mapObjects { item ->
                    Route(
                        address = item.optString("address"),
                        prefixLength = item.optInt("prefixLength"),
                        metric = item.optInt("metric", -1),
                        ipv6 = item.optBoolean("ipv6"),
                    )
                },
                excludedRoutes = root.optJSONArray("excludedRoutes").mapObjects { item ->
                    Route(
                        address = item.optString("address"),
                        prefixLength = item.optInt("prefixLength"),
                        metric = item.optInt("metric", -1),
                        ipv6 = item.optBoolean("ipv6"),
                    )
                },
                dnsServers = root.optJSONArray("dnsServers").mapObjects { item ->
                    DnsServer(
                        address = item.optString("address"),
                        port = item.optInt("port"),
                        ipv6 = item.optBoolean("ipv6"),
                    )
                },
                searchDomains = root.optJSONArray("searchDomains").mapStrings(),
            )
        }

        /** Разбирает список объектов JSON. */
        private fun <T> JSONArray?.mapObjects(block: (JSONObject) -> T): List<T> {
            if (this == null) return emptyList()
            val result = ArrayList<T>(length())
            for (index in 0 until length()) {
                val item = optJSONObject(index) ?: continue
                result.add(block(item))
            }
            return result
        }

        /** Разбирает список строк JSON. */
        private fun JSONArray?.mapStrings(): List<String> {
            if (this == null) return emptyList()
            val result = ArrayList<String>(length())
            for (index in 0 until length()) {
                result.add(optString(index))
            }
            return result
        }
    }
}
