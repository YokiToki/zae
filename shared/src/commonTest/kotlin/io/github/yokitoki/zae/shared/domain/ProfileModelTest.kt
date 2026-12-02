package io.github.yokitoki.zae.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки доменной модели профиля.
 */
class ProfileModelTest {

    @Test
    fun `профиль с дефолтами создаётся`() {
        val metadata = ProfileMetadata(
            id = ProfileId("profile-1"),
            name = "Рабочий сервер",
        )

        assertEquals("profile-1", metadata.id.value)
        assertEquals("Рабочий сервер", metadata.name)
        assertTrue(metadata.remotes.isEmpty())
        assertFalse(metadata.requiresAuth)
        assertEquals(TunnelType.SPLIT, metadata.tunnelType)
    }

    @Test
    fun `пустой идентификатор отклоняется`() {
        assertFailsWith<IllegalArgumentException> {
            ProfileId("  ")
        }
    }

    @Test
    fun `пустое имя профиля отклоняется`() {
        assertFailsWith<IllegalArgumentException> {
            ProfileMetadata(id = ProfileId("profile-1"), name = "")
        }
    }

    @Test
    fun `адрес сервера проверяет порт`() {
        assertFailsWith<IllegalArgumentException> {
            RemoteEndpoint(host = "vpn.example.com", port = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RemoteEndpoint(host = "vpn.example.com", port = 70000)
        }
        assertFailsWith<IllegalArgumentException> {
            RemoteEndpoint(host = "", port = 1194)
        }
    }

    @Test
    fun `профиль без перехвата трафика раздельный`() {
        val metadata = ProfileMetadata(
            id = ProfileId("profile-1"),
            name = "Раздельный",
            hasRedirectGateway = false,
        )

        assertEquals(TunnelType.SPLIT, metadata.tunnelType)
        assertFalse(metadata.tunnelType.isFullTunnel)
    }

    @Test
    fun `профиль с перехватом трафика полный`() {
        val metadata = ProfileMetadata(
            id = ProfileId("profile-1"),
            name = "Полный",
            hasRedirectGateway = true,
        )

        assertEquals(TunnelType.FULL, metadata.tunnelType)
        assertTrue(metadata.tunnelType.isFullTunnel)
    }

    @Test
    fun `профиль наследует свойства метаданных`() {
        val profile = Profile(
            metadata = ProfileMetadata(
                id = ProfileId("profile-1"),
                name = "Сервер",
                remotes = listOf(RemoteEndpoint("vpn.example.com", 1194)),
            ),
            configPath = "/tmp/profile.ovpn",
        )

        assertEquals(ProfileId("profile-1"), profile.id)
        assertEquals("Сервер", profile.name)
        assertEquals(TunnelType.SPLIT, profile.tunnelType)
        assertEquals("/tmp/profile.ovpn", profile.configPath)
    }
}
