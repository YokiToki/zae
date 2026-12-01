package io.github.yokitoki.zae.shared

/**
 * Политика ограничения частоты переподключения.
 *
 * При нестабильной сети туннель может отваливаться много раз подряд.
 * Без ограничения приложение долбило бы сервер и перегружало сеть, а
 * пользователь видел бы мельтешение состояний.
 *
 * Политика вводит три ограничения:
 *
 *  * минимальный интервал между попытками — сразу после обрыва ждать
 *    нечего: сеть ещё не восстановилась;
 *  * увеличивающаяся пауза — каждая следующая неудача ждёт дольше
 *    предыдущей, потому что причина обычно одна и та же (сеть недоступна);
 *  * предел попыток — после исчерпания попыток приложение прекращает
 *    переподключаться и сообщает об ошибке: бесконечный цикл попыток
 *    выглядит как зависшее приложение.
 *
 * Политика не зависит от платформы: её использует сервис VPN на Android
 * и позже клиент на macOS.
 */
class ReconnectPolicy(
    /** Минимальная пауза перед первой повторной попыткой, мс. */
    val minDelayMillis: Long = 5_000,
    /** Максимальная пауза между попытками, мс. */
    val maxDelayMillis: Long = 60_000,
    /** Предел числа неудачных попыток подряд. */
    val maxAttempts: Int = 10,
    /** Во сколько раз увеличивается пауза после каждой неудачи. */
    val backoffFactor: Double = 2.0,
) {

    init {
        require(minDelayMillis > 0) { "минимальная пауза должна быть положительной" }
        require(maxDelayMillis >= minDelayMillis) { "максимальная пауза меньше минимальной" }
        require(maxAttempts > 0) { "предел попыток должен быть положительным" }
        require(backoffFactor >= 1.0) { "коэффициент увеличения паузы не может быть меньше единицы" }
    }

    /** Число неудачных попыток подряд. */
    var failures: Int = 0
        private set

    /** Момент, когда можно предпринять следующую попытку, мс. */
    private var nextAttemptAt: Long = 0

    /**
     * Фиксирует неудачную попытку.
     *
     * @param nowMillis текущее время, мс.
     */
    fun onFailure(nowMillis: Long) {
        failures += 1
        nextAttemptAt = nowMillis + delayAfter(failures)
    }

    /**
     * Фиксирует успешное подключение.
     *
     * Счётчик неудач сбрасывается: после успешного соединения сеть
     * считается работающей, и пауза перед следующим обрывом не нужна.
     */
    fun onSuccess() {
        failures = 0
        nextAttemptAt = 0
    }

    /**
     * Пауза перед попыткой, следующей после [failures] неудач.
     *
     * @param failures число неудачных попыток.
     * @return пауза в миллисекундах.
     */
    fun delayAfter(failures: Int = this.failures): Long {
        if (failures <= 0) {
            return 0
        }
        var delay = minDelayMillis.toDouble()
        repeat(failures - 1) {
            delay *= backoffFactor
            if (delay >= maxDelayMillis) {
                delay = maxDelayMillis.toDouble()
            }
        }
        return delay.toLong().coerceAtMost(maxDelayMillis)
    }

    /**
     * Решение о следующем действии.
     *
     * @param nowMillis текущее время, мс.
     * @return решение политики.
     */
    fun decide(nowMillis: Long): ReconnectDecision {
        if (failures >= maxAttempts) {
            return ReconnectDecision.GiveUp(failures)
        }
        if (nowMillis < nextAttemptAt) {
            return ReconnectDecision.Wait(nextAttemptAt - nowMillis)
        }
        return ReconnectDecision.ConnectNow
    }
}

/** Решение политики переподключения. */
sealed interface ReconnectDecision {

    /** Подключаться можно сразу. */
    data object ConnectNow : ReconnectDecision

    /**
     * Подключаться раньше нельзя: нужно подождать.
     *
     * @param delayMillis сколько осталось ждать, мс.
     */
    data class Wait(val delayMillis: Long) : ReconnectDecision

    /**
     * Попытки исчерпаны: переподключение прекращается.
     *
     * @param attempts число предпринятых попыток.
     */
    data class GiveUp(val attempts: Int) : ReconnectDecision
}
