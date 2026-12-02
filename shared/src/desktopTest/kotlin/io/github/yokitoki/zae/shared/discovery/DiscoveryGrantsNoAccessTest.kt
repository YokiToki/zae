package io.github.yokitoki.zae.shared.discovery

import io.github.yokitoki.zae.shared.domain.Profile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверка того, что обнаружение не даёт доступа к профилям и туннелю.
 *
 * Обнаружение — только указатель «рядом есть устройство». По его
 * результатам нельзя получить профиль, идентификатор сессии или
 * управлять туннелем: типы просто не содержат таких полей, а в
 * интерфейсе нет методов, которые их отдают.
 */
class DiscoveryGrantsNoAccessTest {

    @Test
    fun `найденное устройство не содержит профилей и сессий`() {
        val fields = DiscoveredDevice::class.java.declaredFields
            .filterNot { it.isSynthetic }
            // Служебные статические поля (например, метаданные
            // стабильности Compose) состоянием устройства не являются.
            .filterNot { it.name.startsWith("\$") }
            .filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }

        assertEquals(
            setOf("id", "displayName", "host", "port", "protocolVersion"),
            fields.map { it.name }.toSet(),
        )
        assertTrue(
            fields.none { Profile::class.java.isAssignableFrom(it.type) },
            "У найденного устройства не должно быть поля с профилем",
        )
    }

    @Test
    fun `интерфейс обнаружения не отдаёт профиль и не управляет туннелем`() {
        val methods = DeviceDiscovery::class.java.declaredMethods
            .filterNot { it.isSynthetic }
            .filterNot { it.name.startsWith("\$") }

        assertTrue(
            methods.none { Profile::class.java.isAssignableFrom(it.returnType) },
            "Метод обнаружения не должен возвращать профиль",
        )
        assertTrue(
            methods.none { method ->
                val forbidden = listOf("profile", "tunnel", "session", "connect", "disconnect")
                forbidden.any { method.name.contains(it, ignoreCase = true) }
            },
            "В интерфейсе обнаружения не должно быть методов управления туннелем",
        )
    }

    @Test
    fun `интерфейс обнаружения содержит только операции обнаружения`() {
        val names = DeviceDiscovery::class.java.declaredMethods
            .filterNot { it.isSynthetic }
            .map { it.name }
            .toSet()

        assertEquals(
            setOf("getDevices", "publish", "startDiscovery", "stopDiscovery", "unpublish"),
            names,
        )
    }

    @Test
    fun `реализация обнаружения не пробивает доступ к профилям`() {
        val methods = DefaultDeviceDiscovery::class.java.declaredMethods
            .filterNot { it.isSynthetic }

        assertTrue(
            methods.none { Profile::class.java.isAssignableFrom(it.returnType) },
            "Реализация обнаружения не должна возвращать профиль",
        )
        assertFalse(
            methods.any { method ->
                val forbidden = listOf("profile", "tunnel", "session")
                forbidden.any { method.name.contains(it, ignoreCase = true) }
            },
            "В реализации обнаружения не должно быть методов управления туннелем",
        )
    }
}
