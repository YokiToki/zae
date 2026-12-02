package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import io.github.yokitoki.zae.shared.ovpn.ImportResult

/**
 * Координатор приёма профиля от сопряжённого устройства.
 *
 * Последовательность работы:
 * 1. проверка, что устройство не отозвано;
 * 2. сборка файла по частям с проверкой размера;
 * 3. проверка контрольной суммы;
 * 4. импорт через общий конвейер профилей;
 * 5. при отказе импорта временный файл удаляется.
 *
 * Никаких данных профиля мимо конвейера импорта не проходит: файл
 * проверяется **до** импорта, а не после.
 */
class ProfileReceiver(
    private val importer: ProfileImporter,
    private val revocationChecker: DeviceRevocationChecker,
    private val server: TemporaryImportServer = TemporaryImportServer(),
    private val clock: () -> Long = { 0L },
) {

    private var assembler = ProfileTransferAssembler()
    private var activeDeviceId: String? = null

    /**
     * Начинает приём профиля от устройства.
     *
     * @param deviceId идентификатор сопряжённого устройства.
     * @throws PairingError если устройство отозвано.
     */
    fun begin(deviceId: String) {
        revocationChecker.requireNotRevoked(deviceId)
        assembler = ProfileTransferAssembler()
        activeDeviceId = deviceId
    }

    /**
     * Принимает сообщение с данными файла.
     *
     * @param bytes данные из защищённого канала.
     * @throws PairingError если данные не разбираются или нарушены лимиты.
     */
    fun accept(bytes: ByteArray) {
        when {
            ProfileTransferFormat.isEnd(bytes) -> Unit
            bytes.isNotEmpty() && bytes[0] == ProfileTransferFormat.TYPE_HEADER ->
                assembler.acceptHeader(bytes)

            bytes.isNotEmpty() && bytes[0] == ProfileTransferFormat.TYPE_CHUNK ->
                assembler.acceptChunk(bytes)

            else -> throw PairingError.ChannelIntegrity("неизвестный тип сообщения")
        }
    }

    /**
     * Завершает приём и импортирует профиль.
     *
     * @return результат импорта.
     * @throws PairingError если файл не сошёлся или импорт отклонён.
     */
    fun finish(): ImportResult {
        val received = assembler.finish()
        val result = importer.import(
            suggestedName = received.name.removeSuffix(".ovpn").ifBlank { "Импортированный профиль" },
            content = received.asText(),
        )
        if (result is ImportResult.Failure) {
            // Файл не прошёл конвейер импорта: никаких следов остаться не
            // должно, а пользователь должен увидеть причину.
            throw PairingError.ProfileRejected(result.error.detail)
        }
        activeDeviceId = null
        assembler = ProfileTransferAssembler()
        return result
    }

    /**
     * Прерывает приём и освобождает временное состояние.
     */
    fun abort() {
        assembler.reset()
        activeDeviceId = null
    }

    /**
     * Устройство, от которого идёт текущий приём.
     */
    val currentDeviceId: String? get() = activeDeviceId

    /**
     * Контрольная сумма файла для отправителя.
     */
    fun digestOf(content: ByteArray): ByteArray = Sha256.hash(content)

    /**
     * Время операции.
     */
    fun now(): Long = clock()
}
