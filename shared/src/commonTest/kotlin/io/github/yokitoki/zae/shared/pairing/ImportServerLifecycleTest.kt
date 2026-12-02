package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки жизненного цикла временного сервера импорта.
 */
class ImportServerLifecycleTest {

    @Test
    fun `сервер запускается при инициации передачи`() {
        val server = TemporaryImportServer()

        assertFalse(server.isRunning)

        server.start(operationId = 1L, nowMillis = 0L)

        assertTrue(server.isRunning)
        assertTrue(server.accepts(1L))
    }

    @Test
    fun `сервер останавливается после операции`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        server.stop()

        assertFalse(server.isRunning)
        assertFalse(server.accepts(1L))
    }

    @Test
    fun `сервер нельзя запустить дважды`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        val failed = runCatching { server.start(operationId = 2L, nowMillis = 0L) }

        assertTrue(failed.isFailure)
    }

    @Test
    fun `повторная остановка безопасна`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        server.stop()
        server.stop()

        assertFalse(server.isRunning)
    }

    @Test
    fun `после остановки сервер можно запустить снова`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)
        server.stop()

        server.start(operationId = 2L, nowMillis = 0L)

        assertTrue(server.isRunning)
        assertTrue(server.accepts(2L))
    }
}
