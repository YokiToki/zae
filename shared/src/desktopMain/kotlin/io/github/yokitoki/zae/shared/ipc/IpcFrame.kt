package io.github.yokitoki.zae.shared.ipc

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Кадр защищённого IPC-протокола версии 1.
 *
 * Формат повторяет нативную реализацию (`native/ipc/frame.cpp`):
 * заголовок из 16 байт, затем тело из полей «идентификатор + длина +
 * значение». Числа кодируются в сетевом порядке, строки — UTF-8 без
 * нулевого завершающего байта.
 *
 * @property type тип кадра.
 * @property sequence порядковый номер кадра в соединении.
 * @property fields поля тела.
 */
data class IpcFrame(
    val type: IpcFrameType,
    val sequence: Int = 0,
    val fields: List<IpcField> = emptyList(),
) {

    /**
     * Кодирует кадр в байты.
     */
    fun encode(): ByteArray {
        val body = ByteBuffer.allocate(BODY_BUFFER).order(ByteOrder.BIG_ENDIAN)
        fields.forEach { field ->
            body.putShort(field.id.toShort())
            body.putInt(field.value.size)
            body.put(field.value)
        }

        val header = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
        header.putInt(FRAME_MAGIC)
        header.putShort(PROTOCOL_VERSION.toShort())
        header.putShort(type.code.toShort())
        header.putInt(body.position())
        header.putInt(sequence)

        val result = ByteArray(HEADER_SIZE + body.position())
        header.flip()
        header.get(result, 0, HEADER_SIZE)
        body.flip()
        body.get(result, HEADER_SIZE, body.remaining())
        return result
    }

    /**
     * Возвращает первое поле с указанным идентификатором.
     */
    fun field(id: Int): IpcField? = fields.firstOrNull { it.id == id }

    /**
     * Возвращает строковое поле.
     */
    fun string(id: Int): String? = field(id)?.value?.decodeToString()

    /**
     * Возвращает 32-битное поле.
     */
    fun uint32(id: Int): Long? = field(id)?.value?.let { bytes ->
        if (bytes.size != 4) {
            null
        } else {
            ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
        }
    }

    /**
     * Возвращает 64-битное поле.
     */
    fun uint64(id: Int): Long? = field(id)?.value?.let { bytes ->
        if (bytes.size != 8) {
            null
        } else {
            ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).long
        }
    }

    companion object {

        /** Магическое число кадра: «ZAEF» в сетевом порядке. */
        const val FRAME_MAGIC = 0x5A414546

        /** Версия протокола. */
        const val PROTOCOL_VERSION = 1

        /** Размер заголовка кадра в байтах. */
        const val HEADER_SIZE = 16

        /** Предельный размер тела одного кадра (1 МиБ). */
        const val MAX_FRAME_BODY_SIZE = 1024 * 1024

        /** Предельный размер одного поля тела (512 КиБ). */
        const val MAX_FIELD_VALUE_SIZE = 512 * 1024

        /** Размер буфера тела: поля в кадре немного. */
        private const val BODY_BUFFER = 64 * 1024

        /**
         * Разбирает кадр из байтов.
         *
         * @param data данные кадра.
         * @param offset смещение в буфере.
         * @param length длина данных кадра.
         * @return разобранный кадр либо `null`, если данные повреждены.
         */
        fun decode(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): IpcFrame? {
            if (length < HEADER_SIZE) {
                return null
            }
            val header = ByteBuffer.wrap(data, offset, length).order(ByteOrder.BIG_ENDIAN)
            if (header.int != FRAME_MAGIC) {
                return null
            }
            val version = header.short.toInt() and 0xFFFF
            if (version != PROTOCOL_VERSION) {
                return null
            }
            val type = IpcFrameType.fromCode(header.short.toInt() and 0xFFFF) ?: return null
            val bodyLength = header.int
            if (bodyLength < 0 || bodyLength > MAX_FRAME_BODY_SIZE) {
                return null
            }
            if (length < HEADER_SIZE + bodyLength) {
                return null
            }
            val sequence = header.int

            val body = ByteBuffer.wrap(data, offset + HEADER_SIZE, bodyLength)
                .order(ByteOrder.BIG_ENDIAN)
            val fields = mutableListOf<IpcField>()
            while (body.remaining() >= 6) {
                val id = body.short.toInt() and 0xFFFF
                val size = body.int
                if (size < 0 || size > MAX_FIELD_VALUE_SIZE || size > body.remaining()) {
                    return null
                }
                val value = ByteArray(size)
                body.get(value)
                fields += IpcField(id, value)
            }
            return IpcFrame(type = type, sequence = sequence, fields = fields)
        }
    }
}

/**
 * Поле тела кадра.
 *
 * @property id идентификатор поля.
 * @property value сырые байты значения.
 */
data class IpcField(val id: Int, val value: ByteArray) {

    override fun equals(other: Any?): Boolean =
        other is IpcField && other.id == id && other.value.contentEquals(value)

    override fun hashCode(): Int = id * 31 + value.contentHashCode()
}

/**
 * Типы кадров протокола.
 */
enum class IpcFrameType(val code: Int) {
    /** Рукопожатие клиента. */
    HELLO(0x0001),

    /** Подтверждение рукопожатия. */
    HELLO_ACK(0x0002),

    /** Ошибка. */
    ERROR(0x0003),

    /** Запрос клиента. */
    REQUEST(0x0010),

    /** Ответ помощника. */
    RESPONSE(0x0011),

    /** Событие помощника. */
    EVENT(0x0012),
    ;

    companion object {
        /** Возвращает тип кадра по коду либо `null`. */
        fun fromCode(code: Int): IpcFrameType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Идентификаторы полей тела кадра.
 */
object IpcFieldId {
    /** Имя клиента. */
    const val CLIENT_NAME = 1

    /** Имя помощника. */
    const val SERVER_NAME = 2

    /** Версия протокола. */
    const val PROTOCOL_VERSION = 3

    /** Код ошибки. */
    const val ERROR_CODE = 4

    /** Текст описания. */
    const val MESSAGE = 5

    /** Идентификатор команды. */
    const val COMMAND_ID = 6

    /** Статус ответа. */
    const val STATUS = 7

    /** Идентификатор профиля. */
    const val PROFILE_ID = 8

    /** Конфигурация `.ovpn`. */
    const val CONFIG = 9

    /** Имя пользователя. */
    const val USERNAME = 10

    /** Пароль. */
    const val PASSWORD = 11

    /** Ответ на challenge. */
    const val CHALLENGE_RESPONSE = 12

    /** Идентификатор сессии. */
    const val SESSION_ID = 13

    /** Состояние сессии. */
    const val SESSION_STATE = 14

    /** Идентификатор профиля сессии. */
    const val SESSION_PROFILE_ID = 15

    /** Принято байт. */
    const val BYTES_IN = 16

    /** Отправлено байт. */
    const val BYTES_OUT = 17

    /** Имя интерфейса туннеля. */
    const val TUNNEL_INTERFACE = 18

    /** Состояние системного DNS. */
    const val TUNNEL_DNS_STATE = 19

    /** Адреса DNS туннеля. */
    const val TUNNEL_DNS_SERVERS = 20

    /** Адреса тун-интерфейса. */
    const val TUNNEL_ADDRESSES = 21

    /** Маршруты туннеля. */
    const val TUNNEL_ROUTES = 22

    /** MTU тун-интерфейса. */
    const val TUNNEL_MTU = 23
}

/**
 * Команды клиента.
 */
object IpcCommand {
    /** Список активных сессий. */
    const val LIST_SESSIONS = 1

    /** Подключение по конфигурации. */
    const val CONNECT = 2

    /** Отключение сессии. */
    const val DISCONNECT = 3

    /** Состояние конкретной сессии. */
    const val SESSION_STATE = 4

    /** Проверка живости соединения. */
    const val PING = 5
}
