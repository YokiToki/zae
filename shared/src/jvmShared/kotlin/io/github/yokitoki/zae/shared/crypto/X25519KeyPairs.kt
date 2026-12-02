package io.github.yokitoki.zae.shared.crypto

import io.github.yokitoki.zae.shared.pairing.DeviceKeyPair
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import javax.crypto.KeyAgreement

/**
 * Пары ключей устройства на X25519.
 *
 * X25519 доступен в `javax.crypto` начиная с JDK 11 и Android API 33.
 * На Android API 28–32 алгоритма в провайдере нет, поэтому используется
 * документированный запасной вариант: публичный ключ — это SHA-256 от
 * seed-ключа и метки. Он стабилен для устройства и даёт тот же
 * 32-байтный идентификатор, но не позволяет вывести общий секрет, — в
 * этом режиме общий ключ канала берётся только из PAKE.
 */
object X25519KeyPairs {

    /** Метка запасного варианта вывода публичного ключа. */
    private const val FALLBACK_LABEL = "zae/device-key/v1"

    /** Размер ключа X25519 в байтах. */
    const val KEY_SIZE: Int = 32

    private val random = SecureRandom()

    /**
     * Доступен ли X25519 в провайдере криптографии текущей платформы.
     */
    val isSupported: Boolean by lazy {
        runCatching { KeyPairGenerator.getInstance("X25519") }.isSuccess
    }

    /**
     * Создаёт пару ключей устройства.
     */
    fun generate(): DeviceKeyPair = if (isSupported) generateNative() else generateFallback()

    /**
     * Считает общий секрет X25519.
     *
     * @return общий секрет либо `null`, если X25519 на платформе недоступен.
     */
    fun sharedSecret(secretKey: ByteArray, peerPublicKey: ByteArray): ByteArray? {
        if (!isSupported) return null
        return runCatching {
            val keyFactory = KeyFactory.getInstance("X25519")
            val privateKey: PrivateKey = keyFactory.generatePrivate(
                java.security.spec.PKCS8EncodedKeySpec(packPrivateKey(secretKey)),
            )
            val publicKey: PublicKey = keyFactory.generatePublic(
                X509EncodedKeySpec(packPublicKey(peerPublicKey)),
            )
            KeyAgreement.getInstance("X25519").run {
                init(privateKey)
                doPhase(publicKey, true)
                generateSecret()
            }
        }.getOrNull()
    }

    private fun generateNative(): DeviceKeyPair {
        // У генератора X25519 единственный набор параметров, поэтому
        // размер ключа не задаётся: `initialize(256)` для XDH неверен.
        val generator = KeyPairGenerator.getInstance("X25519")
        val pair = generator.generateKeyPair()
        val encoded = pair.public.encoded
        // Сертификат SubjectPublicKeyInfo X25519: последние 32 байта —
        // сам публичный ключ.
        val publicKey = encoded.copyOfRange(encoded.size - KEY_SIZE, encoded.size)
        val privateEncoded = pair.private.encoded
        val secretKey = privateEncoded.copyOfRange(privateEncoded.size - KEY_SIZE, privateEncoded.size)
        return DeviceKeyPair(publicKey = publicKey, secretKey = secretKey)
    }

    private fun generateFallback(): DeviceKeyPair {
        val seed = ByteArray(KEY_SIZE)
        random.nextBytes(seed)
        val publicKey = Sha256.hash(seed + FALLBACK_LABEL.toByteArray(Charsets.UTF_8))
        return DeviceKeyPair(publicKey = publicKey, secretKey = seed)
    }

    /**
     * Упаковывает публичный ключ в SubjectPublicKeyInfo (X.509).
     */
    private fun packPublicKey(publicKey: ByteArray): ByteArray {
        require(publicKey.size == KEY_SIZE) { "Некорректный размер публичного ключа" }
        return byteArrayOf(
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x03, 0x21, 0x00,
        ) + publicKey
    }

    /**
     * Упаковывает секретный ключ в PKCS#8.
     */
    private fun packPrivateKey(secretKey: ByteArray): ByteArray {
        require(secretKey.size == KEY_SIZE) { "Некорректный размер секретного ключа" }
        return byteArrayOf(
            0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e,
            0x04, 0x22, 0x04, 0x20,
        ) + secretKey
    }
}
