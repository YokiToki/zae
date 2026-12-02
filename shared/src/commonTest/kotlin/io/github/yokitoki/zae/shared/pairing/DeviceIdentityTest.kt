package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Hex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка идентификации устройства.
 *
 * Идентификатор — это SHA-256 от публичного ключа: он стабилен для
 * устройства и одинаков у обеих сторон при одном и том же ключе.
 */
class DeviceIdentityTest {

    @Test
    fun `отпечаток это тридцать два байта`() {
        val fingerprint = DeviceIdentity.fingerprint(ByteArray(32) { it.toByte() })
        assertEquals(32, fingerprint.bytes.size)
        assertEquals(64, fingerprint.hex.length)
    }

    @Test
    fun `отпечаток стабилен для одного и того же ключа`() {
        val publicKey = ByteArray(32) { (it * 3).toByte() }
        assertEquals(
            DeviceIdentity.fingerprint(publicKey),
            DeviceIdentity.fingerprint(publicKey.copyOf()),
        )
    }

    @Test
    fun `разные ключи дают разные отпечатки`() {
        val first = DeviceIdentity.fingerprint(ByteArray(32) { 1 })
        val second = DeviceIdentity.fingerprint(ByteArray(32) { 2 })
        assertNotEquals(first, second)
    }

    @Test
    fun `отпечаток разбирается из шестнадцатеричной строки`() {
        val fingerprint = DeviceIdentity.fingerprint(ByteArray(32) { 9 })
        assertEquals(fingerprint, DeviceId.parseOrNull(fingerprint.hex))
        assertNull(DeviceId.parseOrNull("00"))
        assertNull(DeviceId.parseOrNull("zz"))
    }

    @Test
    fun `пара ключей устройства даёт стабильный идентификатор`() {
        val pair = DeviceKeyPairFactory.generate()
        try {
            assertEquals(32, pair.publicKey.size)
            assertEquals(32, pair.secretKey.size)
            assertEquals(pair.deviceId, DeviceIdentity.fingerprint(pair.publicKey))
        } finally {
            pair.destroy()
        }
    }

    @Test
    fun `уничтожение пары ключей стирает секретную часть`() {
        val pair = DeviceKeyPairFactory.generate()
        pair.destroy()
        assertTrue(pair.secretKey.all { it == 0.toByte() })
    }

    @Test
    fun `секретный ключ не попадает в строковое представление`() {
        val pair = DeviceKeyPairFactory.generate()
        try {
            val text = pair.toString()
            assertFalse(text.contains(Hex.encode(pair.secretKey)))
            assertFalse(text.contains(Hex.encode(pair.publicKey)))
        } finally {
            pair.destroy()
        }
    }
}
