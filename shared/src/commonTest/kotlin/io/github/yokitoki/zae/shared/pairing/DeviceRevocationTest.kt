package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки отзыва сопряжённого устройства.
 *
 * Отозванное устройство теряет право инициировать передачу: проверка
 * выполняется **до** установки защищённого канала, поэтому отзыв не
 * зависит от того, успел ли отозванный устройство начать рукопожатие.
 */
class DeviceRevocationTest {

    @Test
    fun `отозванное устройство не может начать сессию`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-1", "ZAE TV", 100L))
        devices.revoke("device-1", 200L)

        assertFailsWith<PairingError.DeviceRevoked> {
            DeviceRevocationChecker(devices).requireNotRevoked("device-1")
        }
    }

    @Test
    fun `отзыв отмечает устройство в списке`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-1", "ZAE TV", 100L))

        val revoked = devices.revoke("device-1", 500L)

        assertTrue(revoked)
        assertTrue(devices.find("device-1")!!.isRevoked)
        assertEquals(500L, devices.find("device-1")!!.revokedAt)
    }

    @Test
    fun `отозванное устройство отклоняется получателем`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-1", "ZAE TV", 100L))
        val checker = DeviceRevocationChecker(devices)

        assertTrue(checker.isAllowed("device-1"))
        devices.revoke("device-1", 500L)

        assertFalse(checker.isAllowed("device-1"))
        assertFailsWith<PairingError.DeviceRevoked> { checker.requireNotRevoked("device-1") }
    }

    @Test
    fun `отзыв одного устройства не влияет на остальные`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-1", "ZAE TV", 100L))
        devices.save(PairedDevice("device-2", "MacBook", 100L))
        devices.revoke("device-1", 500L)

        val checker = DeviceRevocationChecker(devices)

        assertFalse(checker.isAllowed("device-1"))
        assertTrue(checker.isAllowed("device-2"))
    }

    @Test
    fun `приём профиля от отозванного устройства отклоняется`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-1", "ZAE TV", 100L))
        devices.revoke("device-1", 500L)

        val receiver = ProfileReceiver(
            importer = ProfileImporter(
                MemoryProfileStorage(),
                MemoryMetadataStore(),
            ),
            revocationChecker = DeviceRevocationChecker(devices),
        )

        assertFailsWith<PairingError.DeviceRevoked> { receiver.begin("device-1") }
    }
}
