package io.github.yokitoki.zae.shared.ipc

import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets

/**
 * Клиент защищённого IPC-протокола версии 1.
 *
 * Клиент умеет:
 * - подключаться к помощнику и выполнять рукопожатие;
 * - сообщать о несовместимости версий понятным сообщением;
 * - корректно обрабатывать недоступность сокета (помощник не запущен);
 * - переподключаться после разрыва соединения.
 *
 * Один клиент — одно соединение: команды выполняются по очереди, ответ
 * читается в том же порядке, в котором отправлялись запросы.
 */
class IpcClient(
    private val socketPath: String = DEFAULT_SOCKET_PATH,
    private val clientName: String = "zae-app",
    private val handshakeTimeoutMs: Int = 5_000,
    private val requestTimeoutMs: Int = 5_000,
) {

    private var channel: SocketChannel? = null
    private var sequence = 0
    private var connected = false
    private var versionMismatch = false
    private var serverVersion = 0
    private var serverName = ""

    /** Признак того, что соединение установлено. */
    val isConnected: Boolean get() = connected

    /** Признак несовместимости версий протокола. */
    val hasVersionMismatch: Boolean get() = versionMismatch

    /** Версия протокола помощника. */
    val serverProtocolVersion: Int get() = serverVersion

    /** Имя помощника. */
    val helperName: String get() = serverName

    /**
     * Подключается к помощнику и выполняет рукопожатие.
     *
     * @return `true`, если соединение установлено.
     */
    fun connect(): Boolean {
        close()
        return try {
            val socket = SocketChannel.open(StandardProtocolFamily.UNIX)
            socket.connect(UnixDomainSocketAddress.of(socketPath))
            socket.socket().soTimeout = requestTimeoutMs
            channel = socket

            val hello = IpcFrame(
                type = IpcFrameType.HELLO,
                sequence = nextSequence(),
                fields = listOf(
                    IpcField(
                        IpcFieldId.CLIENT_NAME,
                        clientName.toByteArray(StandardCharsets.UTF_8),
                    ),
                    IpcField(
                        IpcFieldId.PROTOCOL_VERSION,
                        intBytes(IpcFrame.PROTOCOL_VERSION.toLong()),
                    ),
                ),
            )
            writeFrame(hello)

            val ack = readFrame()
            when {
                ack == null -> {
                    close()
                    false
                }

                ack.type == IpcFrameType.ERROR -> {
                    versionMismatch = ack.uint32(IpcFieldId.ERROR_CODE)?.toInt() ==
                        ERROR_VERSION_MISMATCH
                    close()
                    false
                }

                ack.type != IpcFrameType.HELLO_ACK -> {
                    close()
                    false
                }

                else -> {
                    serverVersion = ack.uint32(IpcFieldId.PROTOCOL_VERSION)?.toInt() ?: 0
                    serverName = ack.string(IpcFieldId.SERVER_NAME).orEmpty()
                    connected = true
                    true
                }
            }
        } catch (error: IOException) {
            close()
            false
        } catch (error: UnsupportedOperationException) {
            close()
            false
        }
    }

    /**
     * Закрывает соединение.
     */
    fun close() {
        connected = false
        channel?.close()
        channel = null
    }

    /**
     * Переподключается после разрыва соединения.
     */
    fun reconnect(): Boolean = connect()

    /**
     * Отправляет команду и читает ответ.
     *
     * @param command идентификатор команды.
     * @param fields поля запроса.
     * @return ответ помощника либо `null`, если соединение нарушено.
     */
    fun request(command: Int, fields: List<IpcField> = emptyList()): IpcFrame? {
        if (!connected && !connect()) {
            return null
        }

        val request = IpcFrame(
            type = IpcFrameType.REQUEST,
            sequence = nextSequence(),
            fields = fields + IpcField(
                IpcFieldId.COMMAND_ID,
                intBytes(command.toLong()),
            ),
        )

        if (!writeFrame(request)) {
            return null
        }

        val response = readFrame()
        if (response == null) {
            connected = false
            return null
        }
        if (response.type == IpcFrameType.ERROR) {
            return response
        }
        return response
    }

    /**
     * Читает сведения о сессиях из ответа.
     *
     * Поля сессий идут подряд: новое поле `SessionId` начинает следующую
     * сессию, так же как в нативном клиенте.
     */
    fun parseSessions(frame: IpcFrame): List<IpcSessionInfo> {
        val sessions = mutableListOf<IpcSessionInfo>()
        var current: IpcSessionInfo? = null

        frame.fields.forEach { field ->
            when (field.id) {
                IpcFieldId.SESSION_ID -> {
                    current?.let { sessions += it }
                    current = IpcSessionInfo(id = field.value.decodeToString())
                }

                IpcFieldId.SESSION_PROFILE_ID ->
                    current = current?.copy(profileId = field.value.decodeToString())

                IpcFieldId.SESSION_STATE ->
                    current = current?.copy(state = field.value.toUint32())

                IpcFieldId.BYTES_IN ->
                    current = current?.copy(bytesIn = field.value.toUint64())

                IpcFieldId.BYTES_OUT ->
                    current = current?.copy(bytesOut = field.value.toUint64())

                IpcFieldId.TUNNEL_INTERFACE ->
                    current = current?.copy(interfaceName = field.value.decodeToString())

                IpcFieldId.TUNNEL_DNS_STATE ->
                    current = current?.copy(dnsState = field.value.decodeToString())

                IpcFieldId.TUNNEL_DNS_SERVERS ->
                    current = current?.copy(
                        dnsServers = field.value.decodeToString().splitList(),
                    )

                IpcFieldId.TUNNEL_ADDRESSES ->
                    current = current?.copy(
                        addresses = field.value.decodeToString().splitList(),
                    )

                IpcFieldId.TUNNEL_ROUTES ->
                    current = current?.copy(
                        routes = field.value.decodeToString().splitList(),
                    )

                IpcFieldId.TUNNEL_MTU ->
                    current = current?.copy(mtu = field.value.toUint32().toInt())
            }
        }
        current?.let { sessions += it }

        return sessions
    }

    /**
     * Записывает кадр в сокет.
     */
    private fun writeFrame(frame: IpcFrame): Boolean = try {
        val bytes = frame.encode()
        val buffer = ByteBuffer.wrap(bytes)
        while (buffer.hasRemaining()) {
            channel?.write(buffer) ?: return false
        }
        true
    } catch (error: IOException) {
        connected = false
        false
    }

    /**
     * Читает кадр из сокета.
     */
    private fun readFrame(): IpcFrame? = try {
        val header = ByteBuffer.allocate(IpcFrame.HEADER_SIZE)
        readFully(header)
        val magic = header.flip().order(java.nio.ByteOrder.BIG_ENDIAN).int
        if (magic != IpcFrame.FRAME_MAGIC) {
            null
        } else {
            header.order(java.nio.ByteOrder.BIG_ENDIAN)
            val version = header.short.toInt() and 0xFFFF
            header.short // тип кадра
            val bodyLength = header.int
            header.int // номер кадра

            if (bodyLength < 0 || bodyLength > IpcFrame.MAX_FRAME_BODY_SIZE) {
                null
            } else {
                val body = ByteBuffer.allocate(bodyLength)
                readFully(body)
                IpcFrame.decode(
                    data = header.array() + body.array(),
                    offset = 0,
                    length = IpcFrame.HEADER_SIZE + bodyLength,
                )?.takeIf { version == IpcFrame.PROTOCOL_VERSION }
            }
        }
    } catch (error: IOException) {
        null
    }

    /**
     * Читает указанное число байт в буфер.
     */
    private fun readFully(buffer: ByteBuffer) {
        while (buffer.hasRemaining()) {
            val read = channel?.read(buffer) ?: throw IOException("Соединение закрыто")
            if (read < 0) {
                throw IOException("Помощник закрыл соединение")
            }
        }
    }

    /**
     * Возвращает следующий порядковый номер кадра.
     */
    private fun nextSequence(): Int = ++sequence

    private companion object {
        /** Путь сокета помощника по умолчанию. */
        const val DEFAULT_SOCKET_PATH = "/var/run/zae/helper.sock"

        /** Код ошибки «несовместимая версия протокола». */
        const val ERROR_VERSION_MISMATCH = 2

        /** Кодирует число в байты сетевого порядка. */
        fun intBytes(value: Long): ByteArray {
            val bytes = ByteArray(4)
            for (index in 0 until 4) {
                bytes[3 - index] = ((value shr (index * 8)) and 0xFF).toByte()
            }
            return bytes
        }
    }
}

/**
 * Сведения о сессии в терминах IPC.
 *
 * @property id идентификатор сессии.
 * @property profileId идентификатор профиля.
 * @property state состояние сессии.
 * @property bytesIn принято байт.
 * @property bytesOut отправлено байт.
 * @property interfaceName имя интерфейса туннеля.
 * @property dnsState состояние системного DNS.
 * @property dnsServers адреса DNS туннеля.
 * @property addresses адреса тун-интерфейса.
 * @property routes маршруты туннеля.
 * @property mtu MTU тун-интерфейса.
 */
data class IpcSessionInfo(
    val id: String = "",
    val profileId: String = "",
    val state: Long = 0,
    val bytesIn: Long = 0,
    val bytesOut: Long = 0,
    val interfaceName: String = "",
    val dnsState: String = "",
    val dnsServers: List<String> = emptyList(),
    val addresses: List<String> = emptyList(),
    val routes: List<String> = emptyList(),
    val mtu: Int = 0,
)

/**
 * Разбирает 32-битное число из байтов.
 */
private fun ByteArray.toUint32(): Long {
    if (size != 4) {
        return 0
    }
    var value = 0L
    for (index in 0 until 4) {
        value = (value shl 8) or (this[index].toLong() and 0xFF)
    }
    return value
}

/**
 * Разбирает 64-битное число из байтов.
 */
private fun ByteArray.toUint64(): Long {
    if (size != 8) {
        return 0
    }
    var value = 0L
    for (index in 0 until 8) {
        value = (value shl 8) or (this[index].toLong() and 0xFF)
    }
    return value
}

/**
 * Делит строку со списком значений по запятой.
 */
private fun String.splitList(): List<String> =
    split(',').map { it.trim() }.filter { it.isNotEmpty() }
