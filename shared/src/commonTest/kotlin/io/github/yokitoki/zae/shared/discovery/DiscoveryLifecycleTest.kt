package io.github.yokitoki.zae.shared.discovery

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки жизненного цикла обнаружения.
 *
 * Обнаружение проверяется на подставном транспорте: сеть в тестах не
 * участвует, поэтому результат не зависит от окружения.
 */
class DiscoveryLifecycleTest {

    @Test
    fun `публикация передаёт транспорту только имя и версию`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        discovery.publish("ZAE TV")

        assertEquals(1, transport.publishCount)
        assertEquals("ZAE TV", transport.publishedName)
        assertEquals(
            setOf(ZaeDiscoveryProtocol.TXT_NAME_KEY, ZaeDiscoveryProtocol.TXT_VERSION_KEY),
            transport.publishedAttributes?.keys,
        )
        assertEquals("ZAE TV", transport.publishedAttributes?.get("name"))
        assertEquals("1", transport.publishedAttributes?.get("v"))
    }

    @Test
    fun `публикация возвращает регистрацию с версией протокола`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        val registration = discovery.publish("ZAE TV")

        assertEquals("ZAE TV", registration.displayName)
        assertEquals(ZaeDiscoveryProtocol.PROTOCOL_VERSION, registration.protocolVersion)
    }

    @Test
    fun `повторная публикация снимает предыдущую`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        discovery.publish("ZAE TV")
        discovery.publish("ZAE TV")

        assertEquals(2, transport.publishCount)
        assertEquals(1, transport.unpublishCount)
    }

    @Test
    fun `отписка от публикации снимает службу`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        discovery.publish("ZAE TV")
        discovery.unpublish()

        assertEquals(1, transport.unpublishCount)
    }

    @Test
    fun `повторный запуск обнаружения не создаёт вторую подписку`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        discovery.startDiscovery()
        discovery.startDiscovery()

        assertEquals(1, transport.startCount)
    }

    @Test
    fun `остановка обнаружения снимает подписку`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        discovery.startDiscovery()
        discovery.stopDiscovery()

        assertEquals(1, transport.stopCount)
        assertTrue(discovery.devices.value.isEmpty())
    }

    @Test
    fun `остановка без запуска ничего не делает`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)

        discovery.stopDiscovery()

        assertEquals(0, transport.stopCount)
    }

    @Test
    fun `найденное устройство попадает в список`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)
        discovery.startDiscovery()

        transport.emitFound(device())

        assertEquals(listOf(device()), discovery.devices.value)
    }

    @Test
    fun `повторная находка того же устройства не дублирует запись`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)
        discovery.startDiscovery()

        transport.emitFound(device())
        transport.emitFound(device().copy(displayName = "Другое имя"))

        assertEquals(1, discovery.devices.value.size)
        assertEquals("Другое имя", discovery.devices.value.first().displayName)
    }

    @Test
    fun `исчезновение устройства убирает его из списка`() = runTest {
        val transport = FakeDiscoveryTransport()
        val discovery = DefaultDeviceDiscovery(transport)
        discovery.startDiscovery()
        transport.emitFound(device())

        transport.emitLost("device-1")

        assertTrue(discovery.devices.value.isEmpty())
    }

    @Test
    fun `заглушка обнаружения не публикует и не ищет`() = runTest {
        val discovery = NoopDeviceDiscovery()

        val registration = discovery.publish("ZAE TV")
        discovery.startDiscovery()

        assertEquals("ZAE TV", registration.displayName)
        assertTrue(discovery.devices.value.isEmpty())
    }

    /** Найденное устройство для проверок. */
    private fun device(): DiscoveredDevice = DiscoveredDevice(
        id = "device-1",
        displayName = "ZAE TV",
        host = "192.168.1.10",
        port = 51820,
        protocolVersion = ZaeDiscoveryProtocol.PROTOCOL_VERSION,
    )
}

/**
 * Транспорт обнаружения для тестов: запоминает вызовы и позволяет
 * имитировать находки и потери устройств.
 */
internal class FakeDiscoveryTransport : DiscoveryTransport {

    /** Сколько раз вызывалась публикация. */
    var publishCount: Int = 0

    /** Сколько раз снималась публикация. */
    var unpublishCount: Int = 0

    /** Сколько раз запускался поиск. */
    var startCount: Int = 0

    /** Сколько раз останавливался поиск. */
    var stopCount: Int = 0

    /** Имя устройства последней публикации. */
    var publishedName: String? = null

    /** TXT-записи последней публикации. */
    var publishedAttributes: Map<String, String>? = null

    private var onFound: ((DiscoveredDevice) -> Unit)? = null

    private var onLost: ((String) -> Unit)? = null

    override suspend fun publish(
        displayName: String,
        attributes: Map<String, String>,
    ): DiscoveryRegistration {
        publishCount += 1
        publishedName = displayName
        publishedAttributes = attributes
        return DiscoveryRegistration(
            id = "fake",
            displayName = displayName,
            port = 51820,
            protocolVersion = ZaeDiscoveryProtocol.PROTOCOL_VERSION,
        )
    }

    override suspend fun unpublish() {
        unpublishCount += 1
    }

    override suspend fun startDiscovery(
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (String) -> Unit,
    ) {
        startCount += 1
        this.onFound = onFound
        this.onLost = onLost
    }

    override fun stopDiscovery() {
        stopCount += 1
        onFound = null
        onLost = null
    }

    /** Имитирует находку устройства. */
    fun emitFound(device: DiscoveredDevice) {
        onFound?.invoke(device)
    }

    /** Имитирует исчезновение устройства. */
    fun emitLost(id: String) {
        onLost?.invoke(id)
    }
}
