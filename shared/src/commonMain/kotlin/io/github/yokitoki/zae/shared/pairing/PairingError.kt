package io.github.yokitoki.zae.shared.pairing

/**
 * Ошибки подсистемы сопряжения.
 *
 * Ошибки не содержат код сопряжения и ключей: по тексту ошибки нельзя
 * восстановить секрет.
 */
sealed class PairingError(message: String) : Exception(message) {

    /** Превышен лимит попыток ввода кода. */
    class AttemptLimitExceeded(
        attempts: Int,
    ) : PairingError("Превышено число попыток ввода кода: $attempts")

    /** Истекло время ожидания в сессии сопряжения. */
    class SessionTimeout(
        millis: Long,
    ) : PairingError("Время ожидания сопряжения истекло: $millis мс")

    /** Введён неверный код сопряжения. */
    class WrongCode : PairingError("Код сопряжения неверный")

    /** Устройство отозвано получателем. */
    class DeviceRevoked(
        deviceId: String,
    ) : PairingError("Устройство отозвано: $deviceId")

    /** Нарушена целостность защищённого канала. */
    class ChannelIntegrity(
        detail: String,
    ) : PairingError("Нарушена целостность канала: $detail")

    /** Превышен допустимый размер кадра. */
    class FrameTooLarge(
        size: Int,
        limit: Int,
    ) : PairingError("Кадр превышает допустимый размер: $size при лимите $limit")

    /** Переданный файл не прошёл проверку целостности. */
    class IntegrityMismatch : PairingError("Файл не совпадает с переданной контрольной суммой")

    /** Переданный файл больше допустимого размера. */
    class PayloadTooLarge(
        size: Int,
        limit: Int,
    ) : PairingError("Файл больше допустимого размера: $size при лимите $limit")

    /** Профиль не прошёл проверку и не был импортирован. */
    class ProfileRejected(
        detail: String,
    ) : PairingError("Профиль отклонён: $detail")

    /** Устройство не найдено в сети. */
    class DeviceUnavailable(
        detail: String,
    ) : PairingError("Устройство недоступно: $detail")
}
