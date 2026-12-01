package io.github.yokitoki.zae.tv.native

/**
 * Создание тун-интерфейса по конфигурации, разобранной ядром.
 *
 * Ядро OpenVPN 3 Core получает и разбирает push-опции сервера, а
 * платформенный адаптер применяет полученные настройки к операционной
 * системе. На Android адаптер — [android.net.VpnService.Builder], поэтому
 * ядро передаёт разобранную конфигурацию сюда, а сервис собирает интерфейс.
 *
 * Реализацию подставляет
 * [io.github.yokitoki.zae.tv.vpn.ZaeVpnService]: пока сервис не запущен,
 * интерфейс создать нечем, и ядро получает отказ.
 */
object TunnelFactory {

    @Volatile
    private var factory: ((String) -> Int)? = null

    /** Устанавливает функцию создания интерфейса. */
    fun install(factory: (String) -> Int) {
        this.factory = factory
    }

    /** Убирает функцию создания интерфейса. */
    fun remove() {
        factory = null
    }

    /**
     * Создаёт тун-интерфейс по конфигурации в JSON.
     *
     * @param config конфигурация туннеля, разобранная ядром.
     * @return дескриптор интерфейса или -1, если создать интерфейс не удалось.
     */
    @JvmStatic
    fun create(config: String): Int = factory?.invoke(config) ?: -1
}
