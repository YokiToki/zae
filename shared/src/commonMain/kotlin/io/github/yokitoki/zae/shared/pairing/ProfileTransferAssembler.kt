package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256

/**
 * Сборка переданного файла на стороне получателя.
 *
 * Сборщик проверяет три вещи: объявленный размер не превышает лимит,
 * фактически принято ровно столько байт, сколько объявлено, и
 * контрольная сумма совпадает.
 *
 * Проверка контрольной суммы выполняется **до** импорта профиля: файл с
 * неверной суммой не должен попасть в конвейер импорта даже на мгновение.
 */
class ProfileTransferAssembler(
    private val maxBytes: Int = ProfileTransferFormat.MAX_PROFILE_BYTES,
) {

    private var header: ProfileTransferFormat.Header? = null
    private val buffer = mutableListOf<ByteArray>()

    /**
     * Принимает заголовок файла.
     *
     * @param bytes данные заголовка.
     * @throws PairingError если заголовок не разбирается или размер превышен.
     */
    fun acceptHeader(bytes: ByteArray) {
        val parsed = ProfileTransferFormat.decodeHeader(bytes)
            ?: throw PairingError.ChannelIntegrity("заголовок файла не разбирается")
        if (parsed.totalBytes > maxBytes) {
            throw PairingError.PayloadTooLarge(parsed.totalBytes, maxBytes)
        }
        if (parsed.totalBytes < 0) {
            throw PairingError.ChannelIntegrity("в заголовке отрицательный размер")
        }
        check(header == null) { "заголовок уже принят" }
        header = parsed
    }

    /**
     * Принимает сообщение с данными файла.
     *
     * Тип сообщения определяется по первому байту, поэтому вызывающая
     * сторона не разбирает формат вручную.
     *
     * @param bytes данные из защищённого канала.
     * @throws PairingError если данные не разбираются или нарушены лимиты.
     */
    fun accept(bytes: ByteArray) {
        when {
            bytes.isEmpty() -> throw PairingError.ChannelIntegrity("пустое сообщение")
            bytes[0] == ProfileTransferFormat.TYPE_HEADER -> acceptHeader(bytes)
            bytes[0] == ProfileTransferFormat.TYPE_CHUNK -> acceptChunk(bytes)
            else -> throw PairingError.ChannelIntegrity("неизвестный тип сообщения")
        }
    }

    /**
     * Принимает часть файла.
     *
     * @param bytes данные части.
     * @throws PairingError если часть не разбирается или превышен объём.
     */
    fun acceptChunk(bytes: ByteArray) {
        val chunk = ProfileTransferFormat.decodeChunk(bytes)
            ?: throw PairingError.ChannelIntegrity("часть файла не разбирается")
        val received = buffer.sumOf { it.size } + chunk.size
        if (received > maxBytes) {
            throw PairingError.PayloadTooLarge(received, maxBytes)
        }
        buffer += chunk
    }

    /**
     * Завершает приём файла и проверяет целостность.
     *
     * @return принятый файл.
     * @throws PairingError если размер или контрольная сумма не совпали.
     */
    fun finish(): ReceivedProfile {
        val parsedHeader = header
            ?: throw PairingError.ChannelIntegrity("файл завершён без заголовка")

        val content = ByteArray(buffer.sumOf { it.size })
        var offset = 0
        for (part in buffer) {
            part.copyInto(content, offset)
            offset += part.size
        }

        if (content.size != parsedHeader.totalBytes) {
            throw PairingError.ChannelIntegrity(
                "размер не совпал: ${content.size} при объявленных ${parsedHeader.totalBytes}",
            )
        }

        val digest = Sha256.hash(content)
        if (!digest.contentEquals(parsedHeader.sha256)) {
            throw PairingError.IntegrityMismatch()
        }

        return ReceivedProfile(
            name = parsedHeader.name,
            content = content,
            sha256 = parsedHeader.sha256,
        )
    }

    /**
     * Сбрасывает состояние сборщика.
     *
     * Вызывается при ошибке: принятые части больше не используются.
     */
    fun reset() {
        header = null
        buffer.clear()
    }
}

/**
 * Принятый и проверенный файл профиля.
 */
data class ReceivedProfile(
    val name: String,
    val content: ByteArray,
    val sha256: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReceivedProfile) return false
        return name == other.name &&
            content.contentEquals(other.content) &&
            sha256.contentEquals(other.sha256)
    }

    override fun hashCode(): Int {
        var result = name.hashCode()
        result = 31 * result + content.contentHashCode()
        result = 31 * result + sha256.contentHashCode()
        return result
    }

    /** Содержимое файла как текст. */
    fun asText(): String = content.toString(Charsets.UTF_8)
}
