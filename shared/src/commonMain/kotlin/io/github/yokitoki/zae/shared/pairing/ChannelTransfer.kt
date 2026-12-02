package io.github.yokitoki.zae.shared.pairing

/**
 * Передача данных по защищённому каналу с подтверждением доставки.
 *
 * Поверх шифрования добавляется простой протокол: отправитель помечает
 * сообщение как данные, получатель отвечает подтверждением. Без
 * подтверждения отправитель не знает, дошло ли сообщение, и передача
 * профиля могла бы прерваться молча.
 *
 * Тип сообщения кладётся **внутрь** шифротекста: получатель сети не
 * должен видеть, является ли кадр данными или подтверждением.
 */
class ChannelTransfer(
    private val channel: SecureChannel,
) {

    /**
     * Готовит сообщение с данными.
     *
     * @param payload передаваемые данные.
     * @return кадр для отправки.
     */
    fun sendData(payload: ByteArray): ByteArray {
        val message = ByteArray(1 + payload.size)
        message[0] = TYPE_DATA
        payload.copyInto(message, 1)
        return channel.seal(message)
    }

    /**
     * Готовит подтверждение доставки.
     *
     * @return кадр для отправки.
     */
    fun sendAcknowledgement(): ByteArray = channel.seal(byteArrayOf(TYPE_ACKNOWLEDGEMENT))

    /**
     * Разбирает входящий кадр.
     *
     * @param frame кадр из сети.
     * @return содержимое сообщения.
     * @throws PairingError если тип сообщения неизвестен.
     */
    fun receive(frame: ByteArray): Incoming {
        val plaintext = channel.open(frame)
        if (plaintext.isEmpty()) {
            throw PairingError.ChannelIntegrity("пустое сообщение")
        }
        return when (plaintext[0]) {
            TYPE_DATA -> Incoming.Data(plaintext.copyOfRange(1, plaintext.size))
            TYPE_ACKNOWLEDGEMENT -> Incoming.Acknowledgement
            else -> throw PairingError.ChannelIntegrity("неизвестный тип сообщения")
        }
    }

    /**
     * Входящее сообщение.
     */
    sealed interface Incoming {
        /** Данные, требующие подтверждения. */
        data class Data(val payload: ByteArray) : Incoming {
            override fun equals(other: Any?): Boolean =
                other is Data && payload.contentEquals(other.payload)

            override fun hashCode(): Int = payload.contentHashCode()
        }

        /** Подтверждение доставки ранее принятых данных. */
        data object Acknowledgement : Incoming
    }

    companion object {
        /** Метка сообщения с данными. */
        const val TYPE_DATA: Byte = 0x01

        /** Метка подтверждения доставки. */
        const val TYPE_ACKNOWLEDGEMENT: Byte = 0x02
    }
}
