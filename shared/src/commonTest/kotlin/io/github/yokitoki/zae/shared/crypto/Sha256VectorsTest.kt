package io.github.yokitoki.zae.shared.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Проверка собственной реализации хеширования по эталонным векторам.
 *
 * Векторы взяты из FIPS 180-4 (SHA-256), RFC 4231 (HMAC-SHA256) и
 * RFC 5869 (HKDF-SHA256). Реализация своя и без платформенных API,
 * поэтому сверка с эталоном обязательна.
 */
class Sha256VectorsTest {

    @Test
    fun `хеш строки abc совпадает с эталоном`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Hex.encode(Sha256.hash("abc".toByteArray())),
        )
    }

    @Test
    fun `хеш пустой строки совпадает с эталоном`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Hex.encode(Sha256.hash(ByteArray(0))),
        )
    }

    @Test
    fun `хеш строки из двух блоков совпадает с эталоном`() {
        val text = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Hex.encode(Sha256.hash(text.toByteArray())),
        )
    }

    @Test
    fun `хеш миллиона букв совпадает с эталоном`() {
        val data = ByteArray(1_000_000) { 'a'.code.toByte() }
        assertEquals(
            "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0",
            Hex.encode(Sha256.hash(data)),
        )
    }

    @Test
    fun `хеш считается только по заданному диапазону`() {
        val data = "xxxabcxxx".toByteArray()
        assertEquals(
            Hex.encode(Sha256.hash("abc".toByteArray())),
            Hex.encode(Sha256.digest(data, 3, 3)),
        )
    }

    @Test
    fun `hmac-sha256 совпадает с тестовым случаем RFC 4231 номер 1`() {
        val key = ByteArray(20) { 0x0b }
        val data = "Hi There".toByteArray()
        assertEquals(
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
            Hex.encode(Sha256.hmac(key, data)),
        )
    }

    @Test
    fun `hmac-sha256 совпадает с тестовым случаем RFC 4231 номер 2`() {
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            Hex.encode(Sha256.hmac("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray())),
        )
    }

    @Test
    fun `hmac-sha256 с длинным ключом совпадает с тестовым случаем RFC 4231 номер 6`() {
        val key = ByteArray(131) { 0xaa.toByte() }
        val data = "Test Using Larger Than Block-Size Key - Hash Key First".toByteArray()
        assertEquals(
            "60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            Hex.encode(Sha256.hmac(key, data)),
        )
    }

    @Test
    fun `hkdf-sha256 совпадает с тестовым случаем RFC 5869 номер 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(13) { it.toByte() }
        val info = ByteArray(10) { (0xf0 + it).toByte() }

        val prk = HkdfSha256.extract(salt, ikm)
        assertEquals(
            "077709362c2e32df0ddc3f0dc47bba6390b6c73bb50f9c3122ec844ad7c2b3e5",
            Hex.encode(prk),
        )

        val okm = HkdfSha256.expand(prk, info, 42)
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf" +
                "34007208d5b887185865",
            Hex.encode(okm),
        )

        assertEquals(
            Hex.encode(okm),
            Hex.encode(Sha256.hkdf(ikm, salt, info, 42)),
        )
    }

    @Test
    fun `hkdf-sha256 совпадает с тестовым случаем RFC 5869 номер 3`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = ByteArray(0)
        val info = ByteArray(0)
        assertEquals(
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d" +
                "9d201395faa4b61a96c8",
            Hex.encode(Sha256.hkdf(ikm, salt, info, 42)),
        )
    }

    @Test
    fun `хэширование разных данных даёт разные хеши`() {
        assertNotEquals(
            Hex.encode(Sha256.hash("abc".toByteArray())),
            Hex.encode(Sha256.hash("abd".toByteArray())),
        )
    }

    @Test
    fun `hex-разбор обратен hex-печати`() {
        val data = ByteArray(64) { (it * 7).toByte() }
        val encoded = Hex.encode(data)
        assertEquals(128, encoded.length)
        assertTrue(Hex.decodeOrNull(encoded)!!.contentEquals(data))
        assertEquals(null, Hex.decodeOrNull("0"))
        assertEquals(null, Hex.decodeOrNull("zz"))
    }
}
