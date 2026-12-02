package io.github.yokitoki.zae.shared.pairing

/**
 * Сопряжённое устройство.
 *
 * Хранится только идентификатор (отпечаток публичного ключа), имя и
 * время сопряжения. Код сопряжения и общий ключ не сохраняются: они
 * живут только в памяти и не переживают перезапуск.
 */
data class PairedDevice(
    val deviceId: String,
    val displayName: String,
    val pairedAt: Long,
    val revokedAt: Long? = null,
) {
    /** Отозвано ли устройство. */
    val isRevoked: Boolean get() = revokedAt != null
}

/**
 * Хранилище списка сопряжённых устройств.
 */
interface PairedDeviceStore {

    /** Сохраняет или обновляет запись об устройстве. */
    fun save(device: PairedDevice)

    /** Возвращает запись об устройстве либо `null`. */
    fun find(deviceId: String): PairedDevice?

    /** Возвращает все записи, свежие первыми. */
    fun all(): List<PairedDevice>

    /** Отзывает устройство. */
    fun revoke(deviceId: String, timestamp: Long): Boolean

    /** Удаляет запись об устройстве. */
    fun delete(deviceId: String)
}

/**
 * Хранилище списка сопряжённых устройств в памяти.
 *
 * Используется в тестах и как основа для хранилища на диске.
 */
class InMemoryPairedDeviceStore : PairedDeviceStore {

    private val devices = linkedMapOf<String, PairedDevice>()

    override fun save(device: PairedDevice) {
        devices[device.deviceId] = device
    }

    override fun find(deviceId: String): PairedDevice? = devices[deviceId]

    override fun all(): List<PairedDevice> =
        devices.values.sortedByDescending { it.pairedAt }

    override fun revoke(deviceId: String, timestamp: Long): Boolean {
        val existing = devices[deviceId] ?: return false
        // Повторный отзыв ничего не меняет: устройство уже отозвано.
        if (existing.isRevoked) return false
        devices[deviceId] = existing.copy(revokedAt = timestamp)
        return true
    }

    override fun delete(deviceId: String) {
        devices.remove(deviceId)
    }
}

/**
 * Проверка отзыва устройства.
 *
 * Проверка выполняется **до** установления защищённого канала: отозванное
 * устройство не должно даже начинать handshake, даже если знает
 * действительный код. Код одноразовый и меняется при каждой операции,
 * поэтому отзыв возможен только по идентификатору устройства.
 */
class DeviceRevocationChecker(
    private val store: PairedDeviceStore,
) {

    /**
     * Проверяет, что устройство не отозвано.
     *
     * @param deviceId идентификатор устройства.
     * @throws PairingError если устройство отозвано.
     */
    fun requireNotRevoked(deviceId: String) {
        val device = store.find(deviceId) ?: return
        if (device.isRevoked) {
            throw PairingError.DeviceRevoked(deviceId)
        }
    }

    /**
     * Проверяет, что устройство не отозвано, и возвращает `true`.
     */
    fun isAllowed(deviceId: String): Boolean {
        val device = store.find(deviceId) ?: return true
        return !device.isRevoked
    }
}
