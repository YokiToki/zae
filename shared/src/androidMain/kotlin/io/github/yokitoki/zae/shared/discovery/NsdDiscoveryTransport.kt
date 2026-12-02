package io.github.yokitoki.zae.shared.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.HashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Транспорт обнаружения на Android через `NsdManager`.
 *
 * `NsdManager` требует, чтобы регистрация и поиск шли из потока с
 * Looper, поэтому все вызовы выполняются на главном потоке.
 *
 * Найденная служба обязательно разрешается через `resolveService`:
 * без него неизвестны ни адрес, ни порт устройства.
 *
 * @param context контекст приложения.
 */
class NsdDiscoveryTransport(
    context: Context,
) : DiscoveryTransport {

    private val nsdManager: NsdManager =
        context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    /** Слушатель регистрации опубликованной службы. */
    private var registrationListener: NsdManager.RegistrationListener? = null

    /** Слушатель поиска служб. */
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    /** Опубликованная служба: её нужно снять при отписке. */
    private var publishedService: NsdServiceInfo? = null

    override suspend fun publish(
        displayName: String,
        attributes: Map<String, String>,
    ): DiscoveryRegistration = withContext(AndroidDispatchers.main) {
        suspendCancellableCoroutine { continuation ->
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = instanceNameOf(displayName)
                serviceType = ZaeDiscoveryProtocol.SERVICE_TYPE
                port = FreePorts.findFreePort()
            }
            // TXT-записи задаются по одной: `setAttributes` появился
            // только в API 34 и на старых версиях Android недоступен.
            attributes.forEach { (key, value) -> serviceInfo.setAttribute(key, value) }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {
                    publishedService = info
                    if (continuation.isActive) {
                        continuation.resume(
                            DiscoveryRegistration(
                                id = info.serviceName,
                                displayName = displayName,
                                port = info.port,
                                protocolVersion = ZaeDiscoveryProtocol.PROTOCOL_VERSION,
                            ),
                        )
                    }
                }

                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            IllegalStateException(
                                "Не удалось опубликовать службу mDNS: код $errorCode",
                            ),
                        )
                    }
                }

                override fun onServiceUnregistered(info: NsdServiceInfo) {
                    publishedService = null
                }

                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                    publishedService = null
                }
            }
            registrationListener = listener
            nsdManager.registerService(
                serviceInfo,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )
        }
    }

    override suspend fun unpublish() {
        val listener = registrationListener ?: return
        registrationListener = null
        publishedService = null
        withContext(AndroidDispatchers.main) {
            runCatching { nsdManager.unregisterService(listener) }
        }
    }

    override suspend fun startDiscovery(
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (String) -> Unit,
    ) = withContext(AndroidDispatchers.main) {
        suspendCancellableCoroutine { continuation ->
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {
                    if (continuation.isActive) continuation.resume(Unit)
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    // Без разрешения адрес и порт неизвестны, поэтому
                    // найденную службу обязательно нужно разрезолвить.
                    resolve(serviceInfo, onFound)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    onLost(serviceInfo.serviceName)
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    discoveryListener = null
                    if (continuation.isActive) {
                        continuation.resumeWithException(
                            IllegalStateException(
                                "Не удалось запустить поиск mDNS: код $errorCode",
                            ),
                        )
                    }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            }
            discoveryListener = listener
            nsdManager.discoverServices(
                ZaeDiscoveryProtocol.SERVICE_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )
        }
    }

    override fun stopDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        // Снятие подписки тоже должно идти из потока с Looper.
        AndroidDispatchers.onMain {
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
    }

    override fun close() {
        stopDiscovery()
    }

    /**
     * Разрешает найденную службу и превращает её в найденное устройство.
     *
     * @param serviceInfo найденная служба.
     * @param onFound обработчик найденного устройства.
     */
    private fun resolve(serviceInfo: NsdServiceInfo, onFound: (DiscoveredDevice) -> Unit) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onServiceResolved(info: NsdServiceInfo) {
                val host = info.host?.hostAddress ?: return
                val attributes = attributesOf(info)
                onFound(
                    DiscoveredDevice(
                        id = info.serviceName,
                        displayName = ZaeDiscoveryProtocol.displayNameOf(attributes)
                            ?: info.serviceName,
                        host = host,
                        port = info.port,
                        protocolVersion = ZaeDiscoveryProtocol.protocolVersionOf(attributes)
                            ?: ZaeDiscoveryProtocol.PROTOCOL_VERSION,
                    ),
                )
            }

            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        nsdManager.resolveService(serviceInfo, resolveListener)
    }

    /**
     * Возвращает TXT-записи найденной службы.
     *
     * Android отдаёт значения записей как байты, поэтому они
     * декодируются как строки UTF-8.
     *
     * @param info разрешённая служба.
     */
    private fun attributesOf(info: NsdServiceInfo): Map<String, String> {
        val raw = info.attributes ?: return emptyMap()
        val attributes = mutableMapOf<String, String>()
        for ((key, value) in raw) {
            attributes[key] = if (value == null) "" else String(value, Charsets.UTF_8)
        }
        return attributes
    }

    /**
     * Приводит имя устройства к виду, допустимому для `NsdServiceInfo`.
     *
     * Само имя остаётся в TXT-записи: соседи видят его в исходном виде.
     *
     * @param displayName имя устройства.
     */
    private fun instanceNameOf(displayName: String): String {
        val cleaned = displayName.trim()
            .map { character -> if (character.isLetterOrDigit() || character == '-' || character == '_') character else '-' }
            .joinToString(separator = "")
            .take(MAX_INSTANCE_NAME_LENGTH)
        return cleaned.ifEmpty { "ZAE" }
    }

    private companion object {
        /** Ограничение на длину имени экземпляра службы. */
        const val MAX_INSTANCE_NAME_LENGTH = 63
    }
}

/**
 * Диспетчеры главного потока Android.
 *
 * Основной диспетчер — `Dispatchers.Main`. Модуль
 * `kotlinx-coroutines-android` есть не в каждом приложении, поэтому при
 * его отсутствии используется собственный диспетчер на `Handler` главного
 * Looper: `NsdManager` в любом случае требует вызовов из потока с
 * Looper.
 */
internal object AndroidDispatchers {

    /** Диспетчер главного потока. */
    val main: CoroutineDispatcher = resolveMain()

    /**
     * Выполняет действие в главном потоке.
     *
     * @param block действие.
     */
    fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            handler.post(block)
        }
    }

    private val handler = Handler(Looper.getMainLooper())

    private fun resolveMain(): CoroutineDispatcher {
        val candidate = runCatching { Dispatchers.Main }.getOrNull()
            ?: return HandlerDispatcher
        // Отсутствие модуля `kotlinx-coroutines-android` обнаруживается
        // только при отправке задачи, поэтому проверка выполняется явно.
        return runCatching {
            candidate.dispatch(EmptyCoroutineContext, Runnable { })
            candidate
        }.getOrElse { HandlerDispatcher }
    }

    /** Диспетчер на основе Looper: работает всегда. */
    private object HandlerDispatcher : CoroutineDispatcher() {
        private val handler = Handler(Looper.getMainLooper())

        override fun isDispatchNeeded(context: CoroutineContext): Boolean =
            Looper.myLooper() != handler.looper

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handler.post(block)
        }
    }
}
