package io.github.yokitoki.zae.shared.discovery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки публикуемых данных.
 *
 * Через mDNS уходит только имя устройства и версия протокола: сеть не
 * аутентифицирована, поэтому лишние значения были бы видны любому.
 */
class DiscoveryPublicationTest {

    @Test
    fun `служба публикуется в домене local`() {
        assertEquals("_zae._tcp", ZaeDiscoveryProtocol.SERVICE_TYPE)
        assertEquals("local.", ZaeDiscoveryProtocol.DOMAIN)
    }

    @Test
    fun `txt-запись содержит только имя и версию`() {
        val attributes = ZaeDiscoveryProtocol.buildAttributes("ZAE TV")

        assertEquals(2, attributes.size)
        assertEquals(setOf("name", "v"), attributes.keys)
        assertEquals("ZAE TV", attributes["name"])
        assertEquals("1", attributes["v"])
    }

    @Test
    fun `имя и версия читаются из txt-записи`() {
        val attributes = ZaeDiscoveryProtocol.buildAttributes("ZAE TV")

        assertEquals("ZAE TV", ZaeDiscoveryProtocol.displayNameOf(attributes))
        assertEquals(1, ZaeDiscoveryProtocol.protocolVersionOf(attributes))
    }

    @Test
    fun `у найденного устройства нет лишних полей`() {
        val device = DiscoveredDevice(
            id = "device-1",
            displayName = "ZAE TV",
            host = "192.168.1.10",
            port = 51820,
            protocolVersion = 1,
        )

        // В строке представления перечислены ровно пять полей: любое
        // новое поле с профилем или сессией сразу попало бы сюда.
        val text = device.toString()
        listOf("id", "displayName", "host", "port", "protocolVersion").forEach { field ->
            assertTrue(text.contains(field), "В строке нет поля $field")
        }
        assertEquals(5, text.split(", ").size)
        assertFalse(text.contains("profile", ignoreCase = true))
        assertFalse(text.contains("session", ignoreCase = true))
    }
}
