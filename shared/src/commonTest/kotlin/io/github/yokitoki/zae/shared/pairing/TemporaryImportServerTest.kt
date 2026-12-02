package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки жизненного цикла временного сервера импорта.
 */
class TemporaryImportServerTest {

    @Test
    fun `сервер принимает запросы только своей операции`() {
        val server = TemporaryImportServer()
        server.start(operationId = 7L, nowMillis = 0L)

        assertTrue(server.accepts(7L))
        assertFalse(server.accepts(8L))
    }

    @Test
    fun `остановленный сервер не принимает ничего`() {
        val server = TemporaryImportServer()
        server.start(operationId = 7L, nowMillis = 0L)
        server.stop()

        assertFalse(server.isRunning)
        assertFalse(server.accepts(7L))
        assertEquals(0L, server.currentOperationId)
    }

    @Test
    fun `повторная остановка безопасна`() {
        val server = TemporaryImportServer()
        server.start(operationId = 7L, nowMillis = 0L)
        server.stop()
        server.stop()

        assertFalse(server.isRunning)
    }

    @Test
    fun `сервер нельзя запустить дважды`() {
        val server = TemporaryImportServer()
        server.start(operationId = 7L, nowMillis = 0L)

        val error = runCatching { server.start(operationId = 8L, nowMillis = 0L) }

        assertTrue(error.isFailure)
    }

    @Test
    fun `по истечении времени ожидания сервер считается истёкшим`() {
        val server = TemporaryImportServer(timeoutMillis = 1000L)
        server.start(operationId = 7L, nowMillis = 0L)

        assertFalse(server.isExpired(nowMillis = 999L))
        assertTrue(server.isExpired(nowMillis = 1000L))
        assertTrue(server.isExpired(nowMillis = 5000L))
    }

    @Test
    fun `остановленный сервер не истекает`() {
        val server = TemporaryImportServer(timeoutMillis = 1000L)
        server.start(operationId = 7L, nowMillis = 0L)
        server.stop()

        assertFalse(server.isExpired(nowMillis = 10_000L))
    }
}
