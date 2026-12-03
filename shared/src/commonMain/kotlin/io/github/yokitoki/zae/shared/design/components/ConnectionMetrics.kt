package io.github.yokitoki.zae.shared.design.components

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Форматирование времени подключения и скорости.
 *
 * Значения показываются на главном экране обеих платформ, поэтому
 * форматирование живёт в общем коде: иначе таймер на телевизоре и в
 * окне macOS выглядели бы по-разному.
 */

/**
 * Форматирует время подключения.
 *
 * @param seconds полное число секунд подключения.
 * @return время в виде `ММ:СС`; при часах — `ЧЧ:ММ:СС`.
 */
fun formatConnectionTime(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val secs = safe % 60

    return if (hours > 0) {
        "${pad(hours)}:${pad(minutes)}:${pad(secs)}"
    } else {
        "${pad(minutes)}:${pad(secs)}"
    }
}

/**
 * Форматирует скорость в мегабитах в секунду.
 *
 * Разделитель дробной части — запятая: так запись выглядит одинаково в
 * русском и английском тексте, а привычный формат не зависит от языка
 * системы.
 *
 * @param bytesPerSecond скорость в байтах в секунду.
 * @return скорость с одним знаком после запятой.
 */
fun formatSpeed(bytesPerSecond: Double): String {
    val megabits = bytesPerSecond * 8 / 1_000_000
    val tenths = (megabits * 10).roundToInt()
    val whole = tenths / 10
    val fraction = abs(tenths % 10)
    return "$whole,$fraction"
}

/**
 * Дополняет число ведущим нулём.
 */
private fun pad(value: Long): String = if (value < 10) "0$value" else value.toString()
