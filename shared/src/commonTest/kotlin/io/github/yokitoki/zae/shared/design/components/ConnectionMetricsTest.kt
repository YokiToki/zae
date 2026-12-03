package io.github.yokitoki.zae.shared.design.components

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Проверки форматирования времени подключения и скорости.
 *
 * Формат одинаков на обеих платформах, поэтому проверки живут в общем
 * коде.
 */
class ConnectionMetricsTest {

    @Test
    fun `время подключения меньше часа показывается в минутах и секундах`() {
        assertEquals("00:00", formatConnectionTime(0))
        assertEquals("00:09", formatConnectionTime(9))
        assertEquals("01:05", formatConnectionTime(65))
        assertEquals("59:59", formatConnectionTime(3599))
    }

    @Test
    fun `время подключения больше часа показывает часы`() {
        assertEquals("01:00:00", formatConnectionTime(3600))
        assertEquals("02:03:04", formatConnectionTime(7384))
    }

    @Test
    fun `отрицательное время считается нулём`() {
        assertEquals("00:00", formatConnectionTime(-5))
    }

    @Test
    fun `скорость переводится в мегабиты в секунду`() {
        // 125 000 байт в секунду — это ровно 1 Мбит/с.
        assertEquals("1,0", formatSpeed(125_000.0))
        assertEquals("0,0", formatSpeed(0.0))
        assertEquals("0,1", formatSpeed(12_500.0))
    }

    @Test
    fun `скорость округляется до одного знака`() {
        assertEquals("8,7", formatSpeed(1_090_000.0))
        assertEquals("100,0", formatSpeed(12_500_000.0))
    }
}
