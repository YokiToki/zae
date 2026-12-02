package io.github.yokitoki.zae.shared.pairing

/**
 * Источник времени для таймаутов сессии.
 *
 * Время не берётся из платформы напрямую: так тесты получают
 * управляемый источник и проверяют таймаут без реального ожидания.
 */
fun interface TimeSource {

    /**
     * Текущее время в миллисекундах.
     */
    fun nowMillis(): Long
}

/**
 * Текущее время платформы в миллисекундах.
 */
expect fun currentTimeMillis(): Long

/**
 * Источник времени текущей платформы.
 */
object SystemTimeSource : TimeSource {

    override fun nowMillis(): Long = currentTimeMillis()
}
