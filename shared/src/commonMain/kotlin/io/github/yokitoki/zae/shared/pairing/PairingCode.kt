package io.github.yokitoki.zae.shared.pairing

/**
 * Код сопряжения — ровно шесть цифр.
 *
 * Код живёт недолго: он показывается на одном устройстве и вводится на
 * другом. Код не логируется и не сохраняется, поэтому класс намеренно
 * не имеет обычного `toString`: в журнале и отчётах об ошибках вместо
 * кода должно быть видно только, что код был.
 */
class PairingCode(
    /** Собственно код: шесть цифр. */
    val digits: String,
) {

    init {
        require(digits.length == LENGTH && digits.all { it in '0'..'9' }) {
            "Код сопряжения должен состоять из $LENGTH цифр"
        }
    }

    /**
     * Строковое представление без кода.
     *
     * Именно оно попадает в журналы и отчёты об ошибках.
     */
    override fun toString(): String = "PairingCode(***)"

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairingCode) return false
        return digits == other.digits
    }

    override fun hashCode(): Int = digits.hashCode()

    companion object {

        /** Длина кода сопряжения в цифрах. */
        const val LENGTH: Int = 6

        /** Число возможных кодов. */
        const val SPACE: Int = 1_000_000

        /**
         * Генерирует код.
         *
         * Генерация идёт через криптографически стойкий источник случайных
         * чисел: код — часть секрета PAKE, и его предсказуемость
         * обесценила бы защиту.
         *
         * @param random источник случайных чисел.
         */
        fun generate(random: RandomSource = secureRandomSource()): PairingCode {
            val builder = StringBuilder(LENGTH)
            repeat(LENGTH) {
                builder.append('0' + random.nextInt(10))
            }
            return PairingCode(builder.toString())
        }

        /**
         * Разбирает введённый код.
         *
         * @param text введённая строка.
         * @return код либо `null`, если строка не является шестизначным кодом.
         */
        fun parseOrNull(text: String): PairingCode? {
            val trimmed = text.trim()
            if (trimmed.length != LENGTH) return null
            if (!trimmed.all { it in '0'..'9' }) return null
            return PairingCode(trimmed)
        }

        /**
         * Проверяет, что строка является корректным кодом.
         */
        fun isValid(text: String): Boolean = parseOrNull(text) != null
    }
}

/**
 * Источник случайных чисел.
 *
 * Интерфейс нужен, чтобы общий код не зависел от платформенного API:
 * криптографически стойкий источник живёт в `jvmShared`, а тесты могут
 * подставить предсказуемый.
 */
interface RandomSource {

    /**
     * Возвращает заданное число случайных байтов.
     */
    fun nextBytes(size: Int): ByteArray

    /**
     * Возвращает случайное число из диапазона `[0, bound)`.
     *
     * @param bound верхняя граница (exclusive), должна быть положительной.
     */
    fun nextInt(bound: Int): Int
}

/**
 * Криптографически стойкий источник случайных чисел текущей платформы.
 */
expect fun secureRandomSource(): RandomSource
