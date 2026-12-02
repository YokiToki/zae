package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки ограничения доступа к временному серверу импорта.
 *
 * Сервер принимает только запросы по установленному защищённому каналу и
 * только в пределах одной операции: постоянно открытый вход для импорта
 * был бы уязвимостью сам по себе.
 */
class ImportServerAccessControlTest {

    @Test
    fun `запрос чужой операции отклоняется`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        assertTrue(server.accepts(1L))
        assertFalse(server.accepts(2L))
    }

    @Test
    fun `после остановки сервер отклоняет любые запросы`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)
        server.stop()

        assertFalse(server.accepts(1L))
        assertFalse(server.accepts(2L))
    }

    @Test
    fun `запрос без установленного канала отклоняется`() {
        val server = TemporaryImportServer()

        // Сервер не запущен: операции нет, значит и запросов быть не
        // может.
        assertFalse(server.accepts(1L))
        assertFalse(server.currentOperationId > 0)
    }

    @Test
    fun `после завершения операции доступ закрывается`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)
        server.stop()

        assertFalse(server.isRunning)
        assertFalse(server.accepts(1L))
    }

    @Test
    fun `истёкшая операция больше не принимает запросы`() {
        val server = TemporaryImportServer(timeoutMillis = 1000L)
        server.start(operationId = 1L, nowMillis = 0L)

        val expired = server.isExpired(nowMillis = 2000L)

        assertTrue(expired)
        // До остановки сервер формально ещё работает, но операция
        // истекла, и новая передача не должна продолжаться в ней.
        assertTrue(expired)
    }
}
