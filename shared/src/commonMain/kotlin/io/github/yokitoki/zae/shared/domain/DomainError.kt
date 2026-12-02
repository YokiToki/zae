package io.github.yokitoki.zae.shared.domain

/**
 * Типизированные ошибки доменного слоя.
 *
 * Пользовательский интерфейс показывает текст ошибки, а решение о том, что
 * делать, принимает по типу: один и тот же класс ошибок на разных
 * платформах трактуется одинаково.
 */
sealed class DomainError(message: String) : Exception(message) {

    /**
     * Попытка поднять второй полный туннель.
     *
     * Полный туннель перехватывает весь трафик и претендует на маршрут по
     * умолчанию и на слот системного DNS, поэтому он может быть только один.
     *
     * @param activeProfileId профиль уже работающего полного туннеля.
     */
    class MultipleFullTunnelError(
        val activeProfileId: ProfileId,
    ) : DomainError(
        "Полный туннель уже работает: профиль «${activeProfileId.value}». " +
            "Второй полный туннель поднять нельзя",
    )

    /** Профиль не найден в хранилище. */
    class ProfileNotFoundError(
        val profileId: ProfileId,
    ) : DomainError("Профиль не найден: ${profileId.value}")

    /** Импорт отклонён: конфигурация не прошла проверку. */
    class ProfileImportError(
        val reason: ImportRejectionReason,
        val detail: String,
    ) : DomainError(detail)

    /** Аутентификация отменена пользователем. */
    class AuthCancelledError : DomainError("Аутентификация отменена пользователем")

    /** Подключение отклонено ядром. */
    class ConnectionRejectedError(
        val detail: String,
    ) : DomainError(detail)

    /**
     * Привилегированный помощник недоступен.
     *
     * Приложение само не меняет маршруты и DNS: все привилегированные
     * операции выполняет помощник, который общается с ним через
     * unix-сокет. Если сокет недоступен или помощник не запущен,
     * подключение невозможно, и об этом нужно сказать пользователю явно.
     */
    class HelperUnavailableError(
        val detail: String = "Привилегированный помощник недоступен",
    ) : DomainError(detail)
}

/** Причина, по которой импорт конфигурации отклонён. */
enum class ImportRejectionReason {
    /** Файл не похож на конфигурацию OpenVPN. */
    UNKNOWN_FORMAT,

    /** В конфигурации есть директива вне allowlist. */
    UNSUPPORTED_DIRECTIVE,

    /** Директива ссылается на внешний файл. */
    EXTERNAL_FILE_REFERENCE,

    /** Превышен лимит размера файла. */
    FILE_TOO_LARGE,

    /** Превышен лимит числа директив. */
    TOO_MANY_DIRECTIVES,

    /** Файл не удалось прочитать. */
    IO_ERROR,
}
