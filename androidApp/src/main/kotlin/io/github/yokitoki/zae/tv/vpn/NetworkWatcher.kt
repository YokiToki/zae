package io.github.yokitoki.zae.tv.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log

/**
 * Наблюдатель за основной сетью.
 *
 * Туннель привязан к сети, по которой идёт транспорт к серверу. При смене
 * сети (переход между Wi-Fi и Ethernet, подключение к другой точке доступа)
 * прежнее соединение становится бесполезным: сервер не отвечает по старому
 * маршруту. Поэтому смена сети — повод переподключиться.
 *
 * Наблюдатель также помогает построить интерфейс правильно: сети, на
 * которой построен туннель, указываются как «underlying network», чтобы
 * система не считала туннель замкнутым на себя.
 *
 * Наблюдение ведётся за сетями с транспортом Wi-Fi, мобильной сети и
 * Ethernet, а не за сетью по умолчанию. Причина: пока туннель поднят, сетью
 * по умолчанию для приложения становится собственный туннель, и смена
 * основной сети под ним не видна — наблюдение за основной сетью молчало бы
 * при самом важном для туннеля событии.
 */
class NetworkWatcher(
    context: Context,
    /** Вызывается, когда доступна новая сеть или потеряна текущая. */
    private val onNetworkChanged: (Network?) -> Unit,
) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private var registered = false

    private val callbacks = mutableListOf<ConnectivityManager.NetworkCallback>()

    /** Сеть, по которой сейчас идёт транспорт к серверу. */
    private var currentNetwork: Network? = null

    /**
     * Включает наблюдение за сетью.
     *
     * @param network сеть, на которой сейчас построен туннель, если она
     *   известна: система продолжит наблюдение и за ней.
     */
    fun start(network: Network? = null) {
        if (registered) {
            return
        }
        registered = true
        currentNetwork = network ?: findCurrentUnderlyingNetwork()

        for (transport in TRANSPORTS) {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addTransportType(transport)
                .build()

            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(available: Network) {
                    // Первое сообщение приходит сразу после регистрации и
                    // описывает текущую сеть: это не смена сети. Смена — это
                    // появление другой основной сети.
                    if (available == currentNetwork) {
                        Log.i(TAG, "Сеть прежняя: $available")
                        return
                    }
                    currentNetwork = available
                    Log.i(TAG, "Сеть изменилась: $available")
                    onNetworkChanged(available)
                }

                override fun onLost(lost: Network) {
                    if (lost != currentNetwork) {
                        // Потеряна не та сеть, по которой идёт транспорт:
                        // например, отключили мобильную сеть при активном
                        // Wi-Fi.
                        return
                    }
                    currentNetwork = null
                    Log.i(TAG, "Сеть потеряна")
                    onNetworkChanged(null)
                }
            }

            callbacks.add(callback)
            try {
                connectivityManager.registerNetworkCallback(request, callback)
            } catch (e: SecurityException) {
                Log.w(TAG, "Наблюдение за сетью недоступно: ${e.message}")
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Наблюдение за сетью отклонено: ${e.message}")
            }
        }
    }

    /** Выключает наблюдение за сетью. */
    fun stop() {
        if (!registered) {
            return
        }
        registered = false
        for (callback in callbacks) {
            try {
                connectivityManager.unregisterNetworkCallback(callback)
            } catch (e: IllegalArgumentException) {
                // Регистрация не удалась — снимать нечего.
                Log.i(TAG, "Наблюдение за сетью не было зарегистрировано")
            }
        }
        callbacks.clear()
    }

    /**
     * Текущая основная сеть.
     *
     * @return сеть либо null, если сети нет.
     */
    fun currentNetwork(): Network? = currentNetwork ?: findCurrentUnderlyingNetwork()

    /**
     * Ищет основную сеть среди активных.
     *
     * Сеть по умолчанию не годится: пока туннель поднят, это сам туннель.
     * Поэтому перебираются активные сети и выбирается та, у которой есть
     * транспорт, отличный от VPN.
     */
    private fun findCurrentUnderlyingNetwork(): Network? {
        val active = connectivityManager.allNetworks ?: return null
        for (network in active) {
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: continue
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                continue
            }
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                continue
            }
            return network
        }
        return null
    }

    private companion object {
        const val TAG = "ZaeNetwork"

        val TRANSPORTS = listOf(
            NetworkCapabilities.TRANSPORT_WIFI,
            NetworkCapabilities.TRANSPORT_CELLULAR,
            NetworkCapabilities.TRANSPORT_ETHERNET,
        )
    }
}
