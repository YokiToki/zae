package io.github.yokitoki.zae.shared.crypto

/**
 * Абстракция хеширования.
 *
 * Нужна там, где код работает с хешем как с зависимостью: так можно
 * подменить алгоритм в тестах и не тянуть в общий код конкретную
 * реализацию.
 */
interface Hasher {

    /**
     * Считает хеш данных.
     *
     * @param data данные.
     * @return хеш фиксированной длины.
     */
    fun hash(data: ByteArray): ByteArray
}

/**
 * Хеширование по SHA-256 — реализация по умолчанию.
 */
object Sha256Hasher : Hasher {

    override fun hash(data: ByteArray): ByteArray = Sha256.hash(data)
}

/**
 * Разбор и печать байтов в шестнадцатеричном виде.
 *
 * Отпечаток устройства показывается пользователю и в отчётах, поэтому
 * нужен стабильный текстовый вид без зависимости от платформы.
 */
object Hex {

    private const val DIGITS = "0123456789abcdef"

    /**
     * Печатает байты в виде шестнадцатеричной строки без разделителей.
     */
    fun encode(data: ByteArray): String {
        val result = StringBuilder(data.size * 2)
        for (byte in data) {
            val value = byte.toInt() and 0xFF
            result.append(DIGITS[value ushr 4])
            result.append(DIGITS[value and 0x0F])
        }
        return result.toString()
    }

    /**
     * Разбирает шестнадцатеричную строку.
     *
     * @return байты либо `null`, если строка не является корректным hex.
     */
    fun decodeOrNull(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        val result = ByteArray(text.length / 2)
        for (i in result.indices) {
            val high = digit(text[i * 2]) ?: return null
            val low = digit(text[i * 2 + 1]) ?: return null
            result[i] = ((high shl 4) or low).toByte()
        }
        return result
    }

    private fun digit(char: Char): Int? = when (char) {
        in '0'..'9' -> char - '0'
        in 'a'..'f' -> char - 'a' + 10
        in 'A'..'F' -> char - 'A' + 10
        else -> null
    }
}
