package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelSession
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Сценарий `MultiTunnelMacTest`: несколько туннелей на macOS.
 *
 * Проверяется то, что нельзя увидеть на глаз: выбор активного туннеля
 * при нескольких сессиях и порядок отключения, который не должен оставлять
 * маршруты без владельца.
 */
class MultiTunnelMacTest {

    /**
     * Полный профиль: он перехватывает весь трафик.
     */
    private fun fullProfile(id: String): Profile = Profile(
        metadata = ProfileMetadata(
            id = ProfileId(id),
            name = "Полный $id",
            hasRedirectGateway = true,
        ),
    )

    /**
     * Раздельный профиль: он забирает только свои сети.
     */
    private fun splitProfile(id: String): Profile = Profile(
        metadata = ProfileMetadata(
            id = ProfileId(id),
            name = "Раздельный $id",
        ),
    )

    /**
     * Сессия туннеля в указанном состоянии.
     */
    private fun session(id: String, profileId: String, state: TunnelState): TunnelSession =
        TunnelSession(
            id = SessionId(id),
            profileId = ProfileId(profileId),
            state = state,
        )

    /**
     * Выбор пользователя главнее автоматического выбора.
     */
    @Test
    fun выбранный_пользователем_туннель_главнее_работающего() {
        val sessions = listOf(
            session("s1", "p1", TunnelState.CONNECTED),
            session("s2", "p2", TunnelState.CONNECTED),
        )

        val active = selectActiveSession(sessions, SessionId("s2"))

        assertEquals(SessionId("s2"), active?.id)
    }

    /**
     * Без выбора пользователя активным считается первый работающий.
     */
    @Test
    fun без_выбора_активен_первый_работающий() {
        val sessions = listOf(
            session("s1", "p1", TunnelState.CONNECTING),
            session("s2", "p2", TunnelState.CONNECTED),
        )

        val active = selectActiveSession(sessions, null)

        assertEquals(SessionId("s2"), active?.id)
    }

    /**
     * Пустой список туннелей не оставляет активной сессии.
     */
    @Test
    fun без_туннелей_активной_сессии_нет() {
        assertNull(selectActiveSession(emptyList(), null))
    }

    /**
     * Раздельные туннели отключаются раньше полного.
     */
    @Test
    fun порядок_отключения_сначала_раздельные() {
        val sessions = listOf(
            session("full", "p1", TunnelState.CONNECTED),
            session("split", "p2", TunnelState.CONNECTED),
        )
        val profiles = listOf(fullProfile("p1"), splitProfile("p2"))

        val order = shutdownOrder(sessions, profiles)

        assertEquals(listOf(SessionId("split"), SessionId("full")), order.map { it.id })
    }

    /**
     * Полный туннель без известного профиля отключается последним.
     */
    @Test
    fun неизвестный_профиль_считается_полным() {
        val sessions = listOf(
            session("full", "unknown", TunnelState.CONNECTED),
            session("split", "p2", TunnelState.CONNECTED),
        )
        val profiles = listOf(splitProfile("p2"))

        val order = shutdownOrder(sessions, profiles)

        assertEquals(SessionId("full"), order.last().id)
    }

    /**
     * Имя туннеля берётся из профиля, а при его отсутствии — из
     * идентификатора.
     */
    @Test
    fun имя_туннеля_берётся_из_профиля() {
        val sessions = listOf(session("s1", "p1", TunnelState.CONNECTED))
        val profiles = listOf(fullProfile("p1"))

        assertEquals("Полный p1", tunnelDisplayName(sessions.first(), profiles))
        assertEquals("p2", tunnelDisplayName(session("s2", "p2", TunnelState.IDLE), profiles))
    }

    /**
     * Туннель в промежуточном состоянии уже занимает слот.
     */
    @Test
    fun туннель_в_промежуточном_состоянии_занимает_слот() {
        assertTrue(hasOccupiedTunnel(listOf(session("s1", "p1", TunnelState.CONNECTING))))
        assertTrue(!hasOccupiedTunnel(listOf(session("s1", "p1", TunnelState.ERROR))))
    }
}
