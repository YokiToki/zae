package io.github.yokitoki.zae.shared.discovery

import kotlinx.coroutines.delay
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

/**
 * Транспорт обнаружения на macOS через JmDNS.
 *
 * JmDNS — Java-библиотека, поэтому реализация живёт только в
 * desktop-источниках и не попадает в сборку Android.
 *
 * Публикуется служба `_zae._tcp` в домене `local.` с двумя TXT-записями:
 * именем устройства и версией протокола.
 */
class JmDnsDiscoveryTransport(
    private val instancePrefix: String = "ZAE",
) : DiscoveryTransport {

    /** Защита от гонок: JmDNS не потокобезопасен. */
    private val lock = Any()

    /** Экземпляр JmDNS: создаётся лениво и используется до закрытия. */
    private var jmDns: JmDNS? = null

    /** Опубликованная служба. */
    private var publishedService: ServiceInfo? = null

    /** Слушатель поиска служб. */
    private var serviceListener: ServiceListener? = null

    override suspend fun publish(
        displayName: String,
        attributes: Map<String, String>,
    ): DiscoveryRegistration {
        val serviceInfo = ServiceInfo.create(
            ZaeDiscoveryProtocol.SERVICE_TYPE_FULL,
            instanceNameOf(displayName),
            FreePorts.findFreePort(),
            0,
            0,
            HashMap(attributes),
        )
        val dns = instance()
        register(dns, serviceInfo)
        synchronized(lock) { publishedService = serviceInfo }
        return DiscoveryRegistration(
            id = serviceInfo.qualifiedName,
            displayName = displayName,
            port = serviceInfo.port,
            protocolVersion = ZaeDiscoveryProtocol.PROTOCOL_VERSION,
        )
    }

    override suspend fun unpublish() {
        val service = synchronized(lock) { publishedService.also { publishedService = null } }
            ?: return
        val dns = synchronized(lock) { jmDns } ?: return
        runCatching { dns.unregisterService(service) }
    }

    override suspend fun startDiscovery(
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (String) -> Unit,
    ) {
        val dns = instance()
        val listener = object : ServiceListener {
            override fun serviceAdded(event: ServiceEvent) {
                // Информация об адресе приходит только после разрешения
                // службы: без него известны лишь имя и тип.
                runCatching {
                    dns.requestServiceInfo(event.type, event.name, RESOLVE_TIMEOUT_MS)
                }
            }

            override fun serviceRemoved(event: ServiceEvent) {
                onLost(event.name)
            }

            override fun serviceResolved(event: ServiceEvent) {
                val device = event.info?.let { toDevice(it) } ?: return
                onFound(device)
            }
        }
        synchronized(lock) { serviceListener = listener }
        dns.addServiceListener(ZaeDiscoveryProtocol.SERVICE_TYPE_FULL, listener)
    }

    override fun stopDiscovery() {
        val listener = synchronized(lock) { serviceListener.also { serviceListener = null } }
            ?: return
        val dns = synchronized(lock) { jmDns } ?: return
        runCatching {
            dns.removeServiceListener(ZaeDiscoveryProtocol.SERVICE_TYPE_FULL, listener)
        }
    }

    override fun close() {
        stopDiscovery()
        val dns = synchronized(lock) { jmDns.also { jmDns = null } } ?: return
        runCatching { dns.unregisterAllServices() }
        runCatching { dns.close() }
    }

    /**
     * Регистрирует службу в JmDNS.
     *
     * JmDNS отказывается регистрировать имя, которое ещё освобождается
     * после предыдущей публикации, поэтому регистрация повторяется с
     * небольшой паузой.
     *
     * @param dns экземпляр JmDNS.
     * @param serviceInfo публикуемая служба.
     */
    private suspend fun register(dns: JmDNS, serviceInfo: ServiceInfo) {
        var attempt = 0
        while (true) {
            try {
                dns.registerService(serviceInfo)
                return
            } catch (error: IllegalStateException) {
                attempt += 1
                if (attempt >= REGISTER_ATTEMPTS) {
                    throw IllegalStateException("Не удалось опубликовать службу mDNS", error)
                }
                delay(REGISTER_RETRY_DELAY_MS)
            } catch (error: Exception) {
                throw IllegalStateException("Не удалось опубликовать службу mDNS", error)
            }
        }
    }

    /**
     * Создаёт экземпляр JmDNS, если его ещё нет.
     */
    private fun instance(): JmDNS {
        synchronized(lock) {
            jmDns?.let { return it }
            val created = try {
                JmDNS.create()
            } catch (error: Exception) {
                throw IllegalStateException("Не удалось запустить mDNS", error)
            }
            jmDns = created
            return created
        }
    }

    /**
     * Превращает разрешённую службу в найденное устройство.
     *
     * @param serviceInfo разрешённая служба.
     */
    private fun toDevice(serviceInfo: ServiceInfo): DiscoveredDevice? {
        val host = addressOf(serviceInfo) ?: return null
        val attributes = attributesOf(serviceInfo)
        return DiscoveredDevice(
            id = serviceInfo.qualifiedName,
            displayName = ZaeDiscoveryProtocol.displayNameOf(attributes)
                ?: serviceInfo.name,
            host = host,
            port = serviceInfo.port,
            protocolVersion = ZaeDiscoveryProtocol.protocolVersionOf(attributes)
                ?: ZaeDiscoveryProtocol.PROTOCOL_VERSION,
        )
    }

    /**
     * Возвращает адрес устройства.
     *
     * Если A-запись ещё не разрешена, используется имя хоста: оно
     * разрешается обычным DNS и указывает на то же устройство.
     *
     * @param serviceInfo разрешённая служба.
     */
    private fun addressOf(serviceInfo: ServiceInfo): String? {
        runCatching { serviceInfo.inet4Address?.hostAddress }
            .getOrNull()
            ?.let { return it }
        runCatching { serviceInfo.hostAddress }.getOrNull()?.let { return it }
        return runCatching { serviceInfo.server }.getOrNull()
    }

    /**
     * Возвращает TXT-записи службы.
     *
     * @param serviceInfo разрешённая служба.
     */
    private fun attributesOf(serviceInfo: ServiceInfo): Map<String, String> {
        val attributes = mutableMapOf<String, String>()
        val names = serviceInfo.propertyNames
        while (names.hasMoreElements()) {
            val name = names.nextElement()
            val value = runCatching { serviceInfo.getPropertyString(name) }.getOrNull()
            if (value != null) attributes[name] = value
        }
        return attributes
    }

    /**
     * Приводит имя устройства к виду имени экземпляра службы.
     *
     * @param displayName имя устройства.
     */
    private fun instanceNameOf(displayName: String): String {
        val trimmed = displayName.trim()
        val name = trimmed.ifEmpty { instancePrefix }
        // Точка в имени экземпляра означает вложенность в домене,
        // поэтому она заменяется на дефис.
        return name.replace('.', '-')
    }

    private companion object {
        /** Таймаут разрешения службы, мс. */
        const val RESOLVE_TIMEOUT_MS = 3_000L

        /** Сколько раз пробуется зарегистрировать службу. */
        const val REGISTER_ATTEMPTS = 3

        /** Пауза между попытками регистрации, мс. */
        const val REGISTER_RETRY_DELAY_MS = 500L
    }
}
