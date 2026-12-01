package io.github.yokitoki.zae.tv.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log

/**
 * Наблюдатель за сетью.
 *
 * Туннель привязан к сети, по которой идёт транспорт к серверу. При смене
 * сети (переход между Wi-Fi и Ethernet, подключение к другой точке доступа)
 * прежнее соединение становится бесполезным: сервер не отвечает по старому
 * маршруту. Поэтому смена сети — повод переподключиться.
 *
 * Наблюдатель также помогает построить интерфейс правильно: сети, на
 * которой построен туннель, указываются как «underlying network», чтобы
 * система не считала туннель замкнутым на себя.
 */
class NetworkWatcher(
    context: Context,
    /** Вызывается, когда доступна новая сеть или потеряна текущая. */
    private val onNetworkChanged: (Network?) -> Unit,
) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private var registered = false

    private var callback: ConnectivityManager.NetworkCallback? = null

    /** Сеть по умолчанию на момент последнего известного состояния. */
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
        currentNetwork = connectivityManager.activeNetwork

        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(available: Network) {
                // Первое сообщение приходит сразу после регистрации и
                // описывает текущую сеть: это не смена сети. Смена — это
                // появление другой сети по умолчанию.
                val now = connectivityManager.activeNetwork ?: available
                if (now == currentNetwork) {
                    Log.i(TAG, "Сеть по умолчанию прежняя: $now")
                    return
                }
                currentNetwork = now
                Log.i(TAG, "Сеть по умолчанию изменилась: $now")
                onNetworkChanged(now)
            }

            override fun onLost(lost: Network) {
                if (lost != currentNetwork) {
                    // Потеряна не та сеть, по которой идёт транспорт.
                    return
                }
                currentNetwork = null
                Log.i(TAG, "Сеть по умолчанию потеряна")
                onNetworkChanged(null)
            }
        }

        try {
            // registerDefaultNetworkCallback (API 24+) следит за сетью по
            // умолчанию: именно по ней пойдёт транспорт к серверу.
            connectivityManager.registerDefaultNetworkCallback(requireNotNull(callback))
        } catch (e: SecurityException) {
            Log.w(TAG, "Наблюдение за сетью недоступно: ${e.message}")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Наблюдение за сетью отклонено: ${e.message}")
        }
    }

    /** Выключает наблюдение за сетью. */
    fun stop() {
        if (!registered) {
            return
        }
        registered = false
        try {
            callback?.let { connectivityManager.unregisterNetworkCallback(it) }
        } catch (e: IllegalArgumentException) {
            // Регистрация не удалась — снимать нечего.
            Log.i(TAG, "Наблюдение за сетью не было зарегистрировано")
        }
    }

    /**
     * Текущая сеть по умолчанию.
     *
     * @return сеть либо null, если сети нет.
     */
    fun currentNetwork(): Network? = currentNetwork ?: connectivityManager.activeNetwork

    private companion object {
        const val TAG = "ZaeNetwork"
    }
}
