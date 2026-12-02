package io.github.yokitoki.zae.shared.discovery

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Заглушка обнаружения.
 *
 * Ничего не публикует и ничего не ищет: реализация нужна там, где
 * платформенного транспорта нет. Благодаря ей общий модуль собирается
 * на всех платформах, а тесты не зависят от состояния сети.
 */
class NoopDeviceDiscovery : DeviceDiscovery {

    private val _devices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())

    override val devices: StateFlow<List<DiscoveredDevice>> = _devices.asStateFlow()

    override suspend fun publish(displayName: String): DiscoveryRegistration =
        DiscoveryRegistration(
            id = "noop",
            displayName = displayName,
            port = 0,
            protocolVersion = ZaeDiscoveryProtocol.PROTOCOL_VERSION,
        )

    override suspend fun startDiscovery() = Unit

    override fun stopDiscovery() = Unit

    override suspend fun unpublish() = Unit
}
