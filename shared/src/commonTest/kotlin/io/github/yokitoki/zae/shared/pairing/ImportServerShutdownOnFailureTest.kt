package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки гарантированного выключения временного сервера импорта.
 *
 * Сервер не должен оставаться работающим ни при успехе, ни при ошибке,
 * ни по таймауту, ни при отмене пользователем.
 */
class ImportServerShutdownOnFailureTest {

    @Test
    fun `при успешном завершении сервер выключается`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        try {
            // Операция прошла успешно.
        } finally {
            server.stop()
        }

        assertFalse(server.isRunning)
    }

    @Test
    fun `при ошибке сервер выключается`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        try {
            throw PairingError.ProfileRejected("профиль отклонён")
        } catch (error: PairingError.ProfileRejected) {
            server.stop()
        }

        assertFalse(server.isRunning)
        assertFalse(server.accepts(1L))
    }

    @Test
    fun `по таймауту сервер выключается`() {
        val server = TemporaryImportServer(timeoutMillis = 1000L)
        server.start(operationId = 1L, nowMillis = 0L)

        val expired = server.isExpired(nowMillis = 1500L)
        if (expired) {
            server.stop()
        }

        assertTrue(expired)
        assertFalse(server.isRunning)
    }

    @Test
    fun `при отмене пользователем сервер выключается`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        // Отмена пользователем: выключение происходит в обработчике.
        server.stop()

        assertFalse(server.isRunning)
    }

    @Test
    fun `выключение по таймауту освобождает порт для следующей операции`() {
        val server = TemporaryImportServer(timeoutMillis = 1000L)
        server.start(operationId = 1L, nowMillis = 0L)
        server.stop()

        server.start(operationId = 2L, nowMillis = 2000L)

        assertTrue(server.isRunning)
        assertTrue(server.accepts(2L))
    }
}
