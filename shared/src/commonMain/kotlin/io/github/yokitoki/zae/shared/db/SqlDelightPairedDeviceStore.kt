package io.github.yokitoki.zae.shared.db

import io.github.yokitoki.zae.shared.pairing.PairedDevice
import io.github.yokitoki.zae.shared.pairing.PairedDeviceStore

/**
 * Хранилище списка сопряжённых устройств поверх SQLDelight.
 *
 * Секретов в таблице нет: сохраняются только отпечаток устройства, имя
 * и время сопряжения. Код сопряжения и общий ключ не сохраняются.
 */
class SqlDelightPairedDeviceStore(
    private val database: ZaeDatabase,
) : PairedDeviceStore {

    private val queries get() = database.zaeDatabaseQueries

    override fun save(device: PairedDevice) {
        queries.transaction {
            queries.upsertPairedDevice(
                device_id = device.deviceId,
                display_name = device.displayName,
                paired_at = device.pairedAt,
                revoked_at = device.revokedAt,
            )
        }
    }

    override fun find(deviceId: String): PairedDevice? =
        queries.selectPairedDevice(deviceId).executeAsOneOrNull()?.toPairedDevice()

    override fun all(): List<PairedDevice> =
        queries.selectAllPairedDevices().executeAsList().map { it.toPairedDevice() }

    override fun revoke(deviceId: String, timestamp: Long): Boolean {
        val existing = queries.selectPairedDevice(deviceId).executeAsOneOrNull() ?: return false
        queries.transaction {
            queries.revokePairedDevice(timestamp, deviceId)
        }
        return existing.revoked_at == null
    }

    override fun delete(deviceId: String) {
        queries.transaction {
            queries.deletePairedDevice(deviceId)
        }
    }
}

/**
 * Преобразует строку таблицы в запись о сопряжённом устройстве.
 */
private fun Paired_devices.toPairedDevice(): PairedDevice = PairedDevice(
    deviceId = device_id,
    displayName = display_name,
    pairedAt = paired_at,
    revokedAt = revoked_at,
)
