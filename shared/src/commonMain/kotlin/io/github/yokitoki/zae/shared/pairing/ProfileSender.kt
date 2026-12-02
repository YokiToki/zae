package io.github.yokitoki.zae.shared.pairing

/**
 * Подготовка файла профиля к передаче.
 *
 * Отправитель формирует заголовок с размером и контрольной суммой, затем
 * разбивает файл на части. Контрольная сумма вычисляется вызывающей
 * стороной и передаётся сюда: так подготовка не зависит от реализации
 * хеширования.
 */
object ProfileSender {

    /**
     * Готовит сообщения передачи файла.
     *
     * @param content содержимое файла `.ovpn`.
     * @param sha256 контрольная сумма файла.
     * @param name имя файла для сохранения на принимающей стороне.
     * @return список сообщений: заголовок, части и признак конца.
     * @throws PairingError если файл больше допустимого размера.
     */
    fun prepare(
        content: ByteArray,
        sha256: ByteArray,
        name: String,
    ): List<ByteArray> {
        if (content.size > ProfileTransferFormat.MAX_PROFILE_BYTES) {
            throw PairingError.PayloadTooLarge(
                content.size,
                ProfileTransferFormat.MAX_PROFILE_BYTES,
            )
        }
        if (sha256.size != 32) {
            throw PairingError.ChannelIntegrity("контрольная сумма неверной длины")
        }

        val header = ProfileTransferFormat.Header(
            totalBytes = content.size,
            sha256 = sha256,
            name = name,
        )

        val messages = mutableListOf<ByteArray>()
        messages += ProfileTransferFormat.encodeHeader(header)
        for (chunk in ProfileTransferFormat.split(content)) {
            messages += ProfileTransferFormat.encodeChunk(chunk)
        }
        messages += ProfileTransferFormat.encodeEnd()
        return messages
    }
}
