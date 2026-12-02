package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256

/**
 * Защищённый канал между двумя сопряжёнными устройствами.
 *
 * Канал — двунаправленный, но ключи у сторон разные: ключ отправки
 * первой стороны не совпадает с ключом приёма второй. Расшифровка
 * собственного сообщения поэтому всегда даёт ошибку, а не «успех».
 *
 * Защита от повтора опирается на строго растущий счётчик: кадр с уже
 * виденным или перепрыгнутым счётчиком отвергается. Переупорядочивание
 * кадров тоже означает ошибку.
 *
 * @property maxFrameBytes предельный размер кадра.
 */
class SecureChannel(
    private val sendingCipher: Aead,
    private val receivingCipher: Aead,
    private val sendingNoncePrefix: ByteArray,
    private val receivingNoncePrefix: ByteArray,
    val maxFrameBytes: Int = DEFAULT_MAX_FRAME_BYTES,
) {

    private var sendCounter: Long = 0
    private var expectedReceiveCounter: Long = 0

    /**
     * Шифрует сообщение и увеличивает счётчик отправки.
     *
     * @param plaintext открытые данные.
     * @param associatedData данные, аутентифицируемые, но не шифруемые.
     * @return кадр, готовый к отправке.
     */
    fun seal(plaintext: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray {
        if (plaintext.size > maxFrameBytes) {
            throw PairingError.FrameTooLarge(plaintext.size, maxFrameBytes)
        }
        val sequence = sendCounter
        sendCounter += 1

        val nonce = buildNonce(sendingNoncePrefix, sequence)
        val ciphertext = sendingCipher.seal(nonce, plaintext, associatedData)
        return encodeFrame(sequence, ciphertext)
    }

    /**
     * Расшифровывает кадр и проверяет счётчик.
     *
     * @param frame кадр из сети.
     * @param associatedData данные, аутентифицируемые, но не шифруемые.
     * @return открытые данные.
     * @throws PairingError если кадр повторён, устарел, повреждён или
     *   больше предельного размера.
     */
    fun open(frame: ByteArray, associatedData: ByteArray = ByteArray(0)): ByteArray {
        if (frame.size > maxFrameBytes) {
            throw PairingError.FrameTooLarge(frame.size, maxFrameBytes)
        }
        val (sequence, ciphertext) = decodeFrame(frame)
            ?: throw PairingError.ChannelIntegrity("кадр не разбирается")

        if (sequence != expectedReceiveCounter) {
            // Кадр повторён или пришёл не по порядку: в обоих случаях
            // принимать его нельзя.
            throw PairingError.ChannelIntegrity("нарушен порядок кадров")
        }

        val nonce = buildNonce(receivingNoncePrefix, sequence)
        val plaintext = try {
            receivingCipher.open(nonce, ciphertext, associatedData)
        } catch (error: IllegalArgumentException) {
            throw PairingError.ChannelIntegrity("аутентификация кадра не пройдена")
        }
        expectedReceiveCounter += 1
        return plaintext
    }

    /**
     * Сбрасывает состояние канала.
     *
     * Вызывается при закрытии сессии: ключи и счётчики больше не нужны.
     */
    fun reset() {
        sendCounter = 0
        expectedReceiveCounter = 0
    }

    /**
     * Кодирует кадр: счётчик и шифротекст.
     */
    private fun encodeFrame(sequence: Long, ciphertext: ByteArray): ByteArray {
        val result = ByteArray(SEQUENCE_BYTES + ciphertext.size)
        writeLong(result, 0, sequence)
        ciphertext.copyInto(result, SEQUENCE_BYTES)
        return result
    }

    /**
     * Разбирает кадр.
     */
    private fun decodeFrame(frame: ByteArray): Pair<Long, ByteArray>? {
        if (frame.size <= SEQUENCE_BYTES) {
            return null
        }
        val sequence = readLong(frame, 0)
        val ciphertext = frame.copyOfRange(SEQUENCE_BYTES, frame.size)
        return sequence to ciphertext
    }

    /**
     * Собирает nonce: префикс из ключа и счётчик кадра.
     */
    private fun buildNonce(prefix: ByteArray, sequence: Long): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        prefix.copyInto(nonce, 0, 0, minOf(prefix.size, NONCE_SIZE))
        for (index in 0 until COUNTER_BYTES) {
            nonce[NONCE_SIZE - 1 - index] =
                ((sequence ushr (index * 8)) and 0xFF).toByte()
        }
        return nonce
    }

    private fun writeLong(target: ByteArray, offset: Int, value: Long) {
        for (index in 0 until 8) {
            target[offset + index] =
                ((value ushr ((7 - index) * 8)) and 0xFF).toByte()
        }
    }

    private fun readLong(source: ByteArray, offset: Int): Long {
        var value = 0L
        for (index in 0 until 8) {
            value = (value shl 8) or (source[offset + index].toLong() and 0xFF)
        }
        return value
    }

    companion object {
        /** Предельный размер кадра, байт. */
        const val DEFAULT_MAX_FRAME_BYTES: Int = 64 * 1024

        /** Размер счётчика в кадре, байт. */
        const val SEQUENCE_BYTES: Int = 8

        /** Размер nonce, байт. */
        const val NONCE_SIZE: Int = 12

        /** Число байт счётчика в nonce. */
        const val COUNTER_BYTES: Int = 4

        /**
         * Выводит ключи и префиксы nonce из общего секрета.
         *
         * Ключи направлений различаются метками, а префиксы nonce выводятся
         * из отдельного материала: одинаковые ключи для двух направлений
         * означали бы, что расшифровка своего же сообщения допустима.
         *
         * @param sharedSecret общий секрет, полученный по PAKE.
         * @return пара «ключ отправки, ключ приёма» с префиксами nonce.
         */
        fun deriveKeys(sharedSecret: ByteArray): ChannelKeys {
            require(sharedSecret.size >= 16) {
                "Общий секрет слишком короткий: ${sharedSecret.size} байт"
            }
            val sendingKey = Sha256.hkdf(
                ikm = sharedSecret,
                salt = ByteArray(0),
                info = "zae/channel/send".toByteArray(Charsets.UTF_8),
                length = 32,
            )
            val receivingKey = Sha256.hkdf(
                ikm = sharedSecret,
                salt = ByteArray(0),
                info = "zae/channel/recv".toByteArray(Charsets.UTF_8),
                length = 32,
            )
            val sendingNonce = Sha256.hkdf(
                ikm = sharedSecret,
                salt = ByteArray(0),
                info = "zae/channel/send-nonce".toByteArray(Charsets.UTF_8),
                length = 8,
            )
            val receivingNonce = Sha256.hkdf(
                ikm = sharedSecret,
                salt = ByteArray(0),
                info = "zae/channel/recv-nonce".toByteArray(Charsets.UTF_8),
                length = 8,
            )
            return ChannelKeys(
                sendingKey = sendingKey,
                receivingKey = receivingKey,
                sendingNoncePrefix = sendingNonce,
                receivingNoncePrefix = receivingNonce,
            )
        }
    }
}

/**
 * Ключи канала для обеих сторон.
 *
 * @property sendingKey ключ шифрования исходящих сообщений.
 * @property receivingKey ключ расшифровки входящих сообщений.
 * @property sendingNoncePrefix префикс nonce исходящих сообщений.
 * @property receivingNoncePrefix префикс nonce входящих сообщений.
 */
data class ChannelKeys(
    val sendingKey: ByteArray,
    val receivingKey: ByteArray,
    val sendingNoncePrefix: ByteArray,
    val receivingNoncePrefix: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChannelKeys) return false
        return sendingKey.contentEquals(other.sendingKey) &&
            receivingKey.contentEquals(other.receivingKey) &&
            sendingNoncePrefix.contentEquals(other.sendingNoncePrefix) &&
            receivingNoncePrefix.contentEquals(other.receivingNoncePrefix)
    }

    override fun hashCode(): Int {
        var result = sendingKey.contentHashCode()
        result = 31 * result + receivingKey.contentHashCode()
        result = 31 * result + sendingNoncePrefix.contentHashCode()
        result = 31 * result + receivingNoncePrefix.contentHashCode()
        return result
    }
}
