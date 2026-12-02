package io.github.yokitoki.zae.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки инварианта «не более одного полного туннеля».
 */
class MultipleFullTunnelTest {

    private fun profile(name: String, full: Boolean) = Profile(
        metadata = ProfileMetadata(
            id = ProfileId(name),
            name = name,
            hasRedirectGateway = full,
        ),
    )

    @Test
    fun `первый полный туннель допускается`() {
        TunnelAdmission.requireAdmissible(
            profile = profile("first", full = true),
            activeTunnelTypes = emptyList(),
        )
    }

    @Test
    fun `второй полный туннель отклоняется типизированной ошибкой`() {
        val error = assertFailsWith<DomainError.MultipleFullTunnelError> {
            TunnelAdmission.requireAdmissible(
                profile = profile("second", full = true),
                activeTunnelTypes = listOf(TunnelType.FULL),
                activeProfileId = ProfileId("first"),
            )
        }

        assertEquals(ProfileId("first"), error.activeProfileId)
        assertTrue(error.message.orEmpty().contains("first"))
    }

    @Test
    fun `раздельный туннель допускается при работающем полном`() {
        TunnelAdmission.requireAdmissible(
            profile = profile("split", full = false),
            activeTunnelTypes = listOf(TunnelType.FULL),
            activeProfileId = ProfileId("first"),
        )
    }

    @Test
    fun `несколько раздельных туннелей допускаются`() {
        TunnelAdmission.requireAdmissible(
            profile = profile("split", full = false),
            activeTunnelTypes = listOf(TunnelType.SPLIT, TunnelType.SPLIT),
        )
    }

    @Test
    fun `проверка допустимости возвращает признак без ошибки`() {
        assertTrue(
            TunnelAdmission.isAdmissible(
                profile = profile("split", full = false),
                activeTunnelTypes = listOf(TunnelType.FULL),
            ),
        )
        assertFalse(
            TunnelAdmission.isAdmissible(
                profile = profile("full", full = true),
                activeTunnelTypes = listOf(TunnelType.FULL),
            ),
        )
    }
}
