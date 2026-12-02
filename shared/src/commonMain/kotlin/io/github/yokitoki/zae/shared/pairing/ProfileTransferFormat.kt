package io.github.yokitoki.zae.shared.pairing

/**
 * Формат передачи профиля по защищённому каналу.
 *
 * Профиль `.ovpn` может быть большим, поэтому он передаётся по частям.
 * Формат: заголовок с длиной и контрольной суммой, затем части.
 *
 * Разбор потока вынесен в чистые функции: их можно проверить обычными
 * тестами, без сети.
 */
object ProfileTransferFormat {

    /**
     * Максимальный размер файла конфигурации.
     *
     * Совпадает с лимитом общего конвейера импорта: файл больше лимита
     * всё равно не был бы принят.
     */
    const val MAX_PROFILE_BYTES: Int = 256 * 1024

    /**
     * Максимальный размер одной части.
     *
     * Часть должна помещаться в кадр защищённого канала вместе с
     * заголовком канала.
     */
    const val CHUNK_BYTES: Int = 16 * 1024

    /**
     * Метка типа сообщения: заголовок файла.
     */
    const val TYPE_HEADER: Byte = 0x01

    /**
     * Метка типа сообщения: часть файла.
     */
    const val TYPE_CHUNK: Byte = 0x02

    /**
     * Метка типа сообщения: конец файла.
     */
    const val TYPE_END: Byte = 0x03

    /**
     * Заголовок передаваемого файла.
     *
     * @param totalBytes полный размер файла в байтах.
     * @param sha256 контрольная сумма файла.
     * @param name имя файла для сохранения.
     */
    data class Header(
        val totalBytes: Int,
        val sha256: ByteArray,
        val name: String,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Header) return false
            return totalBytes == other.totalBytes &&
                name == other.name &&
                sha256.contentEquals(other.sha256)
        }

        override fun hashCode(): Int {
            var result = totalBytes
            result = 31 * result + sha256.contentHashCode()
            result = 31 * result + name.hashCode()
            return result
        }
    }

    /**
     * Кодирует заголовок в байты.
     */
    fun encodeHeader(header: Header): ByteArray {
        val nameBytes = header.name.toByteArray(Charsets.UTF_8)
        val result = ByteArray(1 + 4 + 4 + 32 + 2 + nameBytes.size)
        result[0] = TYPE_HEADER
        writeInt(result, 1, header.totalBytes)
        writeInt(result, 5, nameBytes.size)
        header.sha256.copyInto(result, 9)
        writeShort(result, 41, nameBytes.size)
        nameBytes.copyInto(result, 43)
        return result
    }

    /**
     * Разбирает заголовок.
     *
     * @param bytes данные заголовка.
     * @return заголовок либо `null`, если данные не являются заголовком.
     */
    fun decodeHeader(bytes: ByteArray): Header? {
        if (bytes.size < 43 || bytes[0] != TYPE_HEADER) {
            return null
        }
        val totalBytes = readInt(bytes, 1)
        val nameLength = readInt(bytes, 5)
        val sha256 = bytes.copyOfRange(9, 41)
        val storedNameLength = readShort(bytes, 41)
        if (storedNameLength != nameLength || bytes.size < 43 + nameLength) {
            return null
        }
        val name = bytes.copyOfRange(43, 43 + nameLength).toString(Charsets.UTF_8)
        return Header(totalBytes = totalBytes, sha256 = sha256, name = name)
    }

    /**
     * Кодирует часть файла.
     */
    fun encodeChunk(chunk: ByteArray): ByteArray {
        val result = ByteArray(1 + chunk.size)
        result[0] = TYPE_CHUNK
        chunk.copyInto(result, 1)
        return result
    }

    /**
     * Разбирает часть файла.
     *
     * @param bytes данные части.
     * @return содержимое части либо `null`, если данные не являются частью.
     */
    fun decodeChunk(bytes: ByteArray): ByteArray? {
        if (bytes.isEmpty() || bytes[0] != TYPE_CHUNK) {
            return null
        }
        return bytes.copyOfRange(1, bytes.size)
    }

    /**
     * Кодирует признак конца файла.
     */
    fun encodeEnd(): ByteArray = byteArrayOf(TYPE_END)

    /**
     * Проверяет, что данные означают конец файла.
     */
    fun isEnd(bytes: ByteArray): Boolean = bytes.size == 1 && bytes[0] == TYPE_END

    /**
     * Делит файл на части заданного размера.
     *
     * @param content содержимое файла.
     * @return список частей.
     */
    fun split(content: ByteArray): List<ByteArray> {
        if (content.isEmpty()) {
            return emptyList()
        }
        val chunks = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < content.size) {
            val end = minOf(offset + CHUNK_BYTES, content.size)
            chunks += content.copyOfRange(offset, end)
            offset = end
        }
        return chunks
    }

    private fun writeInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 24).toByte()
        target[offset + 1] = (value ushr 16).toByte()
        target[offset + 2] = (value ushr 8).toByte()
        target[offset + 3] = value.toByte()
    }

    private fun writeShort(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value ushr 8).toByte()
        target[offset + 1] = value.toByte()
    }

    private fun readInt(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 24) or
            ((source[offset + 1].toInt() and 0xFF) shl 16) or
            ((source[offset + 2].toInt() and 0xFF) shl 8) or
            (source[offset + 3].toInt() and 0xFF)

    private fun readShort(source: ByteArray, offset: Int): Int =
        ((source[offset].toInt() and 0xFF) shl 8) or
            (source[offset + 1].toInt() and 0xFF)
}
