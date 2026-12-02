package io.github.yokitoki.zae.shared.ovpn

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки политики IPv6.
 */
class Ipv6PolicyTest {

    @Test
    fun `директива добавляется в конец конфигурации`() {
        val config = Ipv6Policy.apply("client\nremote host 1194\n", allowed = true)

        assertTrue(config.contains(Ipv6Policy.ALLOW))
        assertTrue(config.trimEnd().endsWith(Ipv6Policy.ALLOW))
    }

    @Test
    fun `повторное добавление не дублирует директиву`() {
        val once = Ipv6Policy.apply("client\n", allowed = true)
        val twice = Ipv6Policy.apply(once, allowed = true)

        assertEquals(1, twice.lines().count { it.trim() == Ipv6Policy.ALLOW })
    }

    @Test
    fun `противоречащая директива заменяется`() {
        val config = Ipv6Policy.apply(
            "client\n${Ipv6Policy.ALLOW}\n",
            allowed = false,
        )

        assertFalse(config.lines().any { it.trim() == Ipv6Policy.ALLOW })
        assertEquals(1, config.lines().count { it.trim() == Ipv6Policy.BLOCK })
    }

    @Test
    fun `политика читается из конфигурации`() {
        assertTrue(Ipv6Policy.isAllowed("client\n${Ipv6Policy.ALLOW}\n"))
        assertFalse(Ipv6Policy.isAllowed("client\n${Ipv6Policy.BLOCK}\n"))
        assertFalse(Ipv6Policy.isAllowed("client\nremote host 1194\n"))
    }

    @Test
    fun `исходная конфигурация не меняется`() {
        val original = "client\nremote host 1194\n"

        Ipv6Policy.apply(original, allowed = true)

        assertEquals("client\nremote host 1194\n", original)
    }
}
