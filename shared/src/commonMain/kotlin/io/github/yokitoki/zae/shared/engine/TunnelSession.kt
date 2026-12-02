package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlinx.serialization.Serializable

/**
 * Идентификатор сессии туннеля.
 *
 * Выдаётся ядром при создании сессии и остаётся действительным до её
 * завершения.
 */
@Serializable
data class SessionId(val value: String) {
    init {
        require(value.isNotBlank()) { "Идентификатор сессии не может быть пустым" }
    }

    override fun toString(): String = value
}

/**
 * Счётчики трафика сессии.
 */
@Serializable
data class TunnelStats(
    val bytesIn: Long = 0,
    val bytesOut: Long = 0,
    val packetsIn: Long = 0,
    val packetsOut: Long = 0,
    val connectedSeconds: Long = 0,
) {
    companion object {
        /** Нулевые счётчики. */
        val ZERO = TunnelStats()
    }
}

/**
 * Состояние сессии туннеля.
 *
 * Модель отражает то, что видит интерфейс: идентификатор сессии, профиль,
 * состояние, счётчики трафика и, если сервер ждёт ответа, — запрос
 * аутентификации.
 */
@Serializable
data class TunnelSession(
    val id: SessionId,
    val profileId: ProfileId,
    val state: TunnelState = TunnelState.IDLE,
    val stats: TunnelStats = TunnelStats.ZERO,
    val authChallenge: AuthChallenge? = null,
    val errorMessage: String? = null,
    val tunnelInterface: String? = null,
    val tunnelMtu: Int? = null,
    val tunnelAddresses: List<String> = emptyList(),
    val tunnelDnsServers: List<String> = emptyList(),
    val tunnelDnsState: String? = null,
) {
    /** Признак того, что сессия ждёт ответа пользователя. */
    val awaitsAuthentication: Boolean
        get() = state == TunnelState.AUTHENTICATING && authChallenge != null

    /**
     * Признак того, что сессия занимает слот туннеля.
     *
     * Слот занимают сессии в промежуточных и активных состояниях: идущая
     * аутентификация уже заняла маршруты и слот DNS, поэтому новый полный
     * туннель в этот момент поднимать нельзя.
     */
    val isOccupyingSlot: Boolean
        get() = state != TunnelState.IDLE && state != TunnelState.ERROR
}
