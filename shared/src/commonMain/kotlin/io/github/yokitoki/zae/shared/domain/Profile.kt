package io.github.yokitoki.zae.shared.domain

import kotlinx.serialization.Serializable

/**
 * Идентификатор профиля подключения.
 *
 * Идентификатор переживает переименование профиля и импорт копии: по нему
 * хранятся метаданные и состояние сессии.
 */
@Serializable
data class ProfileId(val value: String) {
    init {
        require(value.isNotBlank()) { "Идентификатор профиля не может быть пустым" }
    }

    override fun toString(): String = value
}

/**
 * Тип туннеля.
 *
 * Значение определяется профилем, а не текущим состоянием соединения:
 * полный туннель перехватывает весь трафик, раздельный — только свои сети.
 */
@Serializable
enum class TunnelType {
    /** Полный туннель: весь внешний трафик идёт через VPN. */
    FULL,

    /** Раздельный туннель: в VPN идёт только трафик перечисленных сетей. */
    SPLIT,
    ;

    val isFullTunnel: Boolean get() = this == FULL
}

/**
 * Адрес сервера, к которому выполняется подключение.
 *
 * Один профиль может содержать несколько адресов: клиент перебирает их
 * по очереди, пока один не ответит.
 */
@Serializable
data class RemoteEndpoint(
    val host: String,
    val port: Int,
    val protocol: TransportProtocol = TransportProtocol.UDP,
) {
    init {
        require(host.isNotBlank()) { "Адрес сервера не может быть пустым" }
        require(port in 1..65535) { "Недопустимый порт сервера: $port" }
    }
}

/** Протокол транспорта до сервера. */
@Serializable
enum class TransportProtocol {
    UDP,
    TCP,
    TCP_CLIENT,
    ;

    val isTcp: Boolean get() = this == TCP || this == TCP_CLIENT
}

/**
 * Метаданные профиля: то, что безопасно показывать и хранить.
 *
 * Сюда не попадают ни пароли, ни одноразовые коды, ни содержимое ключей:
 * метаданные показываются в интерфейсе и уходят в экспорт данных.
 */
@Serializable
data class ProfileMetadata(
    val id: ProfileId,
    val name: String,
    val remotes: List<RemoteEndpoint> = emptyList(),
    val protocol: TransportProtocol? = null,
    val ciphers: List<String> = emptyList(),
    val requiresAuth: Boolean = false,
    val hasStaticChallenge: Boolean = false,
    val hasRedirectGateway: Boolean = false,
    val hasCompLzo: Boolean = false,
    val routeCount: Int = 0,
    /**
     * Разрешён ли IPv6 в туннеле.
     *
     * По умолчанию IPv6 запрещён: полный туннель перехватывает весь
     * трафик, и IPv6 в нём без явного согласия пользователя ушёл бы в
     * открытую сеть мимо туннеля. Раздельный туннель оставляет IPv6
     * только по явному opt-in.
     */
    val ipv6Allowed: Boolean = false,
    val configFileName: String? = null,
    val importedAt: Long = 0L,
    val lastUsedAt: Long? = null,
) {
    init {
        require(name.isNotBlank()) { "Имя профиля не может быть пустым" }
        require(routeCount >= 0) { "Число маршрутов не может быть отрицательным" }
    }

    /**
     * Тип туннеля профиля.
     *
     * Профиль считается полным туннелем, если сервер требует перехвата
     * всего трафика: только такой туннель претендует на маршрут по умолчанию
     * и на слот системного DNS.
     */
    val tunnelType: TunnelType
        get() = if (hasRedirectGateway) TunnelType.FULL else TunnelType.SPLIT
}

/**
 * Профиль подключения: метаданные плюс путь к файлу конфигурации.
 *
 * Содержимое файла не дублируется в профиле: источником правды остаётся
 * файл `.ovpn`, а профиль описывает, что о нём известно.
 */
data class Profile(
    val metadata: ProfileMetadata,
    val configPath: String? = null,
) {
    val id: ProfileId get() = metadata.id
    val name: String get() = metadata.name
    val tunnelType: TunnelType get() = metadata.tunnelType
}
