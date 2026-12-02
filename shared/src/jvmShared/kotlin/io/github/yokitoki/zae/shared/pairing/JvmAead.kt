package io.github.yokitoki.zae.shared.pairing

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AEAD на AES-256-GCM.
 *
 * Реализация опирается на платформенный шифр: своя реализация GCM в
 * общем коде была бы лишним источником ошибок, а обе платформы (Android
 * TV и macOS) дают AES-GCM из `javax.crypto`.
 *
 * Длина nonce — 12 байт, как рекомендует стандарт GCM. Тег аутентификации
 * — 128 бит.
 */
class JvmAead(
    private val key: ByteArray,
) : Aead {

    init {
        require(key.size == KEY_SIZE) {
            "Ключ AES-256 должен быть $KEY_SIZE байт, получено ${key.size}"
        }
    }

    private val secretKey = SecretKeySpec(key, "AES")

    override fun seal(
        nonce: ByteArray,
        plaintext: ByteArray,
        associatedData: ByteArray,
    ): ByteArray {
        requireNonce(nonce)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            secretKey,
            GCMParameterSpec(TAG_BITS, nonce),
        )
        cipher.updateAAD(associatedData)
        return cipher.doFinal(plaintext)
    }

    override fun open(
        nonce: ByteArray,
        ciphertext: ByteArray,
        associatedData: ByteArray,
    ): ByteArray {
        requireNonce(nonce)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey,
            GCMParameterSpec(TAG_BITS, nonce),
        )
        cipher.updateAAD(associatedData)
        return try {
            cipher.doFinal(ciphertext)
        } catch (error: GeneralSecurityException) {
            // Тег не сошёлся: сообщение подделано или повреждено. Текст
            // ошибки намеренно не содержит деталей шифра.
            throw IllegalArgumentException("Аутентификация сообщения не пройдена")
        }
    }

    private fun requireNonce(nonce: ByteArray) {
        require(nonce.size == NONCE_SIZE) {
            "Nonce должен быть $NONCE_SIZE байт, получено ${nonce.size}"
        }
    }

    companion object {
        /** Длина ключа AES-256, байт. */
        const val KEY_SIZE: Int = 32

        /** Длина nonce, байт. */
        const val NONCE_SIZE: Int = 12

        /** Длина тега аутентификации, бит. */
        const val TAG_BITS: Int = 128

        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
