package io.github.yokitoki.zae.shared.discovery

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Общая логика обнаружения поверх платформенного транспорта.
 *
 * Класс отвечает за жизненный цикл: публикацию, повторный запуск поиска
 * без второй подписки и снятие подписки при остановке. Само общение с
 * сетью делает [DiscoveryTransport].
 *
 * @param transport платформенный транспорт обнаружения.
 */
class DefaultDeviceDiscovery(
    private val transport: DiscoveryTransport,
) : DeviceDiscovery {

    private val _devices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())

    override val devices: StateFlow<List<DiscoveredDevice>> = _devices.asStateFlow()

    /** Признак того, что поиск уже запущен. */
    private var discovering: Boolean = false

    /** Признак того, что служба уже опубликована. */
    private var published: Boolean = false

    override suspend fun publish(displayName: String): DiscoveryRegistration {
        // Повторная публикация заменяет предыдущую: иначе в сети остаётся
        // мёртвый экземпляр службы с устаревшим именем.
        if (published) {
            transport.unpublish()
        }
        val registration = transport.publish(
            displayName = displayName,
            attributes = ZaeDiscoveryProtocol.buildAttributes(displayName),
        )
        published = true
        return registration
    }

    override suspend fun unpublish() {
        if (!published) return
        published = false
        transport.unpublish()
    }

    override suspend fun startDiscovery() {
        // Вторая подписка не нужна: она продублировала бы находки и
        // мешала снять подписку при остановке.
        if (discovering) return
        discovering = true
        transport.startDiscovery(
            onFound = { device ->
                _devices.update { current ->
                    current.filterNot { it.id == device.id } + device
                }
            },
            onLost = { id ->
                _devices.update { current -> current.filterNot { it.id == id } }
            },
        )
    }

    override fun stopDiscovery() {
        if (!discovering) return
        discovering = false
        transport.stopDiscovery()
        // Список очищается: после остановки поиска данные о соседях
        // больше не действительны.
        _devices.value = emptyList()
    }

    /**
     * Освобождает ресурсы транспорта.
     */
    fun close() {
        stopDiscovery()
        transport.close()
    }
}
