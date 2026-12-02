package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Hex
import io.github.yokitoki.zae.shared.crypto.Sha256

/**
 * Отпечаток устройства — стабильный идентификатор из 32 байт.
 *
 * Это хеш публичного ключа устройства: он не секретен (нужен для
 * отзыва и отображения), но и не должен путаться с ключом сессии.
 */
class DeviceId private constructor(
    /** Байты отпечатка. */
    val bytes: ByteArray,
) {

    init {
        require(bytes.size == SIZE) { "Отпечаток устройства должен содержать $SIZE байт" }
    }

    /** Отпечаток в виде шестнадцатеричной строки. */
    val hex: String get() = Hex.encode(bytes)

    override fun toString(): String = "DeviceId($hex)"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DeviceId) return false
        return bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = bytes.contentHashCode()

    companion object {

        /** Размер отпечатка в байтах. */
        const val SIZE: Int = 32

        /**
         * Строит отпечаток из готовых байтов.
         */
        fun fromBytes(bytes: ByteArray): DeviceId {
            require(bytes.size == SIZE) { "Отпечаток устройства должен содержать $SIZE байт" }
            return DeviceId(bytes.copyOf())
        }

        /**
         * Разбирает отпечаток из шестнадцатеричной строки.
         */
        fun parseOrNull(hex: String): DeviceId? {
            val bytes = Hex.decodeOrNull(hex) ?: return null
            if (bytes.size != SIZE) return null
            return DeviceId(bytes)
        }
    }
}

/**
 * Идентификация устройства.
 */
object DeviceIdentity {

    /**
     * Считает отпечаток устройства по его публичному ключу.
     *
     * @param publicKey публичный ключ устройства (32 байта для X25519).
     * @return отпечаток из 32 байт.
     */
    fun fingerprint(publicKey: ByteArray): DeviceId =
        DeviceId.fromBytes(Sha256.hash(publicKey))
}

/**
 * Пара ключей устройства.
 *
 * Секретная часть не должна попадать в журналы: `toString` её не
 * показывает.
 */
class DeviceKeyPair(
    /** Публичный ключ устройства. */
    val publicKey: ByteArray,
    /** Секретный ключ устройства. */
    val secretKey: ByteArray,
) {

    /** Отпечаток устройства. */
    val deviceId: DeviceId get() = DeviceIdentity.fingerprint(publicKey)

    override fun toString(): String = "DeviceKeyPair(***)"

    /** Затирает секретную часть ключа. */
    fun destroy() {
        secretKey.fill(0)
    }
}

/**
 * Генератор пары ключей устройства текущей платформы.
 */
expect object DeviceKeyPairFactory {

    /**
     * Создаёт новую пару ключей устройства.
     */
    fun generate(): DeviceKeyPair
}
