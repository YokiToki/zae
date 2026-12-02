package io.github.yokitoki.zae.shared.pairing

/**
 * Временный сервер импорта.
 *
 * Сервер живёт только на время одной операции передачи и обязан быть
 * выключен на всех путях выхода: при успехе, при ошибке, по таймауту и
 * при отмене пользователем. Для этого используется `finally`.
 *
 * Сервер принимает только запросы, пришедшие по установленному
 * защищённому каналу, и только в пределах одной операции: постоянно
 * открытый вход для импорта был бы уязвимостью сам по себе.
 */
class TemporaryImportServer(
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {

    private var running = false
    private var operationId: Long = 0
    private var startedAt: Long = 0

    /**
     * Признак того, что сервер запущен.
     */
    val isRunning: Boolean get() = running

    /**
     * Идентификатор текущей операции.
     *
     * Возвращает `0`, если сервер не запущен: вне операции принимать
     * запросы нельзя.
     */
    val currentOperationId: Long get() = if (running) operationId else 0L

    /**
     * Запускает сервер на время операции.
     *
     * @param operationId идентификатор операции.
     * @param nowMillis текущее время.
     * @throws IllegalStateException если сервер уже запущен.
     */
    fun start(operationId: Long, nowMillis: Long) {
        check(!running) { "Сервер импорта уже запущен" }
        this.operationId = operationId
        this.startedAt = nowMillis
        this.running = true
    }

    /**
     * Останавливает сервер.
     *
     * Повторный вызов безопасен: сервер уже не работает.
     */
    fun stop() {
        running = false
        operationId = 0
        startedAt = 0
    }

    /**
     * Проверяет, что запрос относится к текущей операции.
     *
     * @param requestedOperationId идентификатор операции из запроса.
     * @return `true`, если запрос можно обрабатывать.
     */
    fun accepts(requestedOperationId: Long): Boolean =
        running && requestedOperationId == operationId

    /**
     * Проверяет, не истекло ли время ожидания.
     *
     * @param nowMillis текущее время.
     * @return `true`, если время истекло.
     */
    fun isExpired(nowMillis: Long): Boolean =
        running && nowMillis - startedAt >= timeoutMillis

    companion object {
        /** Время ожидания по умолчанию: операция передачи не должна длиться вечно. */
        const val DEFAULT_TIMEOUT_MILLIS: Long = 60_000L
    }
}
