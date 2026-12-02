package io.github.yokitoki.zae.shared.pairing

/**
 * Создание защищённого канала из общего секрета.
 *
 * Стороны используют обратные роли: инициатор отправляет тем ключом,
 * который ответчик принимает, и наоборот. Поэтому направления
 * согласованы без дополнительного обмена.
 */
object JvmSecureChannelFactory {

    /**
     * Создаёт канал для одной стороны.
     *
     * @param sharedSecret общий секрет, полученный по PAKE.
     * @param initiator `true` для инициатора рукопожатия.
     * @param maxFrameBytes предельный размер кадра.
     */
    fun create(
        sharedSecret: ByteArray,
        initiator: Boolean,
        maxFrameBytes: Int = SecureChannel.DEFAULT_MAX_FRAME_BYTES,
    ): SecureChannel {
        val keys = SecureChannel.deriveKeys(sharedSecret)
        return if (initiator) {
            SecureChannel(
                sendingCipher = JvmAead(keys.sendingKey),
                receivingCipher = JvmAead(keys.receivingKey),
                sendingNoncePrefix = keys.sendingNoncePrefix,
                receivingNoncePrefix = keys.receivingNoncePrefix,
                maxFrameBytes = maxFrameBytes,
            )
        } else {
            SecureChannel(
                sendingCipher = JvmAead(keys.receivingKey),
                receivingCipher = JvmAead(keys.sendingKey),
                sendingNoncePrefix = keys.receivingNoncePrefix,
                receivingNoncePrefix = keys.sendingNoncePrefix,
                maxFrameBytes = maxFrameBytes,
            )
        }
    }
}
