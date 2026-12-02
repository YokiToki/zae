package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка кода сопряжения: формат, генерация и разбор.
 */
class PairingCodeTest {

    @Test
    fun `сгенерированный код состоит из шести цифр`() {
        repeat(20) {
            val code = PairingCode.generate()
            assertEquals(PairingCode.LENGTH, code.digits.length)
            assertTrue(code.digits.all { it in '0'..'9' })
        }
    }

    @Test
    fun `генерация использует переданный источник случайных чисел`() {
        val fixed = object : RandomSource {
            override fun nextBytes(size: Int): ByteArray = ByteArray(size) { 7 }

            override fun nextInt(bound: Int): Int = 7 % bound
        }
        assertEquals(PairingCode("777777"), PairingCode.generate(fixed))
    }

    @Test
    fun `коды генерируются разными`() {
        val codes = (1..50).map { PairingCode.generate().digits }.toSet()
        assertTrue(codes.size > 1, "Все коды оказались одинаковыми")
    }

    @Test
    fun `корректный код разбирается`() {
        assertEquals(PairingCode("427319"), PairingCode.parseOrNull("427319"))
        assertEquals(PairingCode("427319"), PairingCode.parseOrNull(" 427319 "))
        assertTrue(PairingCode.isValid("000000"))
    }

    @Test
    fun `некорректный код не разбирается`() {
        assertNull(PairingCode.parseOrNull("42731"))
        assertNull(PairingCode.parseOrNull("4273190"))
        assertNull(PairingCode.parseOrNull("42731a"))
        assertNull(PairingCode.parseOrNull(""))
        assertFalse(PairingCode.isValid("abcdef"))
    }

    @Test
    fun `код сравнивается по значению`() {
        assertEquals(PairingCode("427319"), PairingCode("427319"))
        assertNotEquals(PairingCode("427319"), PairingCode("427318"))
        assertEquals(PairingCode("427319").hashCode(), PairingCode("427319").hashCode())
    }

    @Test
    fun `некорректный код не создаётся`() {
        val failure = runCatching { PairingCode("42") }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
