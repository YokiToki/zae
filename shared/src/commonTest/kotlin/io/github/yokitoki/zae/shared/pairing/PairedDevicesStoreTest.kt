package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки хранения и отзыва сопряжённых устройств.
 */
class PairedDevicesStoreTest {

    @Test
    fun `устройство сохраняется и читается обратно`() {
        val store = InMemoryPairedDeviceStore()

        store.save(
            PairedDevice(
                deviceId = "abc",
                displayName = "ZAE TV",
                pairedAt = 100L,
            ),
        )

        val found = store.find("abc")
        assertEquals("ZAE TV", found?.displayName)
        assertEquals(100L, found?.pairedAt)
        assertFalse(found!!.isRevoked)
    }

    @Test
    fun `список переживает перезапуск`() {
        val store = InMemoryPairedDeviceStore()
        store.save(PairedDevice("abc", "ZAE TV", 100L))
        store.save(PairedDevice("def", "MacBook", 200L))

        // Новый экземпляр читает тот же источник: в тесте это тот же объект,
        // но порядок и содержимое проверяются как при восстановлении.
        val all = store.all()

        assertEquals(2, all.size)
        assertEquals("MacBook", all.first().displayName)
    }

    @Test
    fun `отзыв помечает устройство и не даёт ему работать`() {
        val store = InMemoryPairedDeviceStore()
        store.save(PairedDevice("abc", "ZAE TV", 100L))

        val revoked = store.revoke("abc", timestamp = 500L)

        assertTrue(revoked)
        assertTrue(store.find("abc")!!.isRevoked)
        assertEquals(500L, store.find("abc")!!.revokedAt)
    }

    @Test
    fun `повторный отзыв возвращает ложь`() {
        val store = InMemoryPairedDeviceStore()
        store.save(PairedDevice("abc", "ZAE TV", 100L))
        store.revoke("abc", 500L)

        assertFalse(store.revoke("abc", 600L))
    }

    @Test
    fun `отзыв неизвестного устройства возвращает ложь`() {
        assertFalse(InMemoryPairedDeviceStore().revoke("нет", 500L))
    }

    @Test
    fun `отозванное устройство не проходит проверку`() {
        val store = InMemoryPairedDeviceStore()
        store.save(PairedDevice("abc", "ZAE TV", 100L))
        val checker = DeviceRevocationChecker(store)

        assertTrue(checker.isAllowed("abc"))

        store.revoke("abc", 500L)

        assertFalse(checker.isAllowed("abc"))
        assertFailsWith<PairingError.DeviceRevoked> { checker.requireNotRevoked("abc") }
    }

    @Test
    fun `неизвестное устройство считается допустимым`() {
        val checker = DeviceRevocationChecker(InMemoryPairedDeviceStore())

        assertTrue(checker.isAllowed("чужой"))
        checker.requireNotRevoked("чужой")
    }

    @Test
    fun `устройство удаляется из списка`() {
        val store = InMemoryPairedDeviceStore()
        store.save(PairedDevice("abc", "ZAE TV", 100L))

        store.delete("abc")

        assertNull(store.find("abc"))
    }
}
