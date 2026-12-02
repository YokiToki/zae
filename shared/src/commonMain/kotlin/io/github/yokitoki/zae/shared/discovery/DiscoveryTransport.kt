package io.github.yokitoki.zae.shared.discovery

/**
 * Платформенный транспорт обнаружения.
 *
 * Описывает минимальный набор примитивов, который нужен общей логике
 * обнаружения: публикация службы, поиск служб и снятие подписки.
 * Конкретная реализация использует `NsdManager` на Android и JmDNS на
 * macOS.
 */
interface DiscoveryTransport {

    /**
     * Публикует службу обнаружения.
     *
     * @param displayName имя устройства.
     * @param attributes набор TXT-записей службы.
     */
    suspend fun publish(
        displayName: String,
        attributes: Map<String, String>,
    ): DiscoveryRegistration

    /**
     * Снимает ранее опубликованную службу.
     */
    suspend fun unpublish()

    /**
     * Начинает поиск служб `_zae._tcp`.
     *
     * @param onFound вызывается для каждого найденного устройства.
     * @param onLost вызывается для устройства, исчезнувшего из сети.
     */
    suspend fun startDiscovery(
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (String) -> Unit,
    )

    /**
     * Останавливает поиск и снимает подписку.
     */
    fun stopDiscovery()

    /**
     * Освобождает ресурсы транспорта.
     */
    fun close() = Unit
}
