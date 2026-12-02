package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.TunnelType
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelSession

/**
 * Выбор активного туннеля.
 *
 * На macOS туннелей может быть несколько, поэтому «активный» — это тот,
 * который выбрал пользователь. Если выбор сделан, он главный; иначе
 * активным считается первый работающий туннель, а если работающих нет —
 * первый известный.
 *
 * @param sessions все сессии туннелей.
 * @param selectedSessionId туннель, выбранный пользователем.
 * @return активная сессия либо `null`, если туннелей нет.
 */
fun selectActiveSession(
    sessions: List<TunnelSession>,
    selectedSessionId: SessionId?,
): TunnelSession? =
    sessions.firstOrNull { it.id == selectedSessionId }
        ?: sessions.firstOrNull { it.state.isActive }
        ?: sessions.firstOrNull()

/**
 * Порядок отключения туннелей.
 *
 * Раздельные туннели отключаются первыми, полный — последним: так
 * маршруты и DNS не остаются без владельца. Профиль, которого нет в
 * списке, считается полным: такой туннель отключается последним.
 *
 * @param sessions все сессии туннелей.
 * @param profiles известные профили.
 * @return сессии в порядке отключения.
 */
fun shutdownOrder(
    sessions: List<TunnelSession>,
    profiles: List<Profile>,
): List<TunnelSession> {
    val types = profiles.associate { it.id to it.tunnelType }
    val (full, split) = sessions.partition { session ->
        types[session.profileId]?.isFullTunnel ?: true
    }
    return split + full
}

/**
 * Имя туннеля для показа пользователю.
 *
 * @param session сессия туннеля.
 * @param profiles известные профили.
 * @return имя профиля либо идентификатор, если профиль неизвестен.
 */
fun tunnelDisplayName(
    session: TunnelSession,
    profiles: List<Profile>,
): String = profiles.firstOrNull { it.id == session.profileId }?.name
    ?: session.profileId.value

/**
 * Признак того, что туннель работает и занимает слот.
 *
 * @param sessions сессии туннелей.
 * @return `true`, если хотя бы один туннель занимает слот.
 */
fun hasOccupiedTunnel(sessions: List<TunnelSession>): Boolean =
    sessions.any { it.isOccupyingSlot }

/**
 * Ищет профиль для подключения.
 *
 * @param profiles известные профили.
 * @param selectedProfileId профиль, выбранный пользователем.
 * @return выбранный профиль либо первый известный.
 */
fun resolveProfile(
    profiles: List<Profile>,
    selectedProfileId: ProfileId?,
): Profile? = profiles.firstOrNull { it.id == selectedProfileId }
    ?: profiles.firstOrNull()

/**
 * Признак полного туннеля у профиля.
 *
 * @param profile профиль.
 * @return `true`, если профиль задаёт полный туннель.
 */
fun isFullTunnelProfile(profile: Profile): Boolean = profile.tunnelType == TunnelType.FULL
