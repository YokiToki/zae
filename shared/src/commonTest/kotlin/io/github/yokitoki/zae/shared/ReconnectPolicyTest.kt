package io.github.yokitoki.zae.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Проверки политики ограничения частоты переподключения.
 *
 * Политика — единственное место, где решается, сколько раз приложение
 * может долбить сервер при нестабильной сети. Ошибка здесь выглядит как
 * лавина попыток подключения или как зависшее приложение.
 */
class ReconnectPolicyTest {

    /** Первая попытка после обрыва ждёт минимальную паузу. */
    @Test
    fun первая_неудача_ждёт_минимальную_паузу() {
        val policy = ReconnectPolicy(minDelayMillis = 5_000, maxDelayMillis = 60_000)

        policy.onFailure(1_000)

        assertEquals(5_000, policy.delayAfter())
        val decision = policy.decide(1_000)
        assertIs<ReconnectDecision.Wait>(decision)
        assertEquals(5_000, decision.delayMillis)
    }

    /** Каждая следующая неудача ждёт дольше предыдущей. */
    @Test
    fun пауза_увеличивается() {
        val policy = ReconnectPolicy(minDelayMillis = 1_000, maxDelayMillis = 60_000, backoffFactor = 2.0)

        policy.onFailure(0)
        assertEquals(1_000, policy.delayAfter())
        policy.onFailure(0)
        assertEquals(2_000, policy.delayAfter())
        policy.onFailure(0)
        assertEquals(4_000, policy.delayAfter())
    }

    /** Пауза не растёт бесконечно. */
    @Test
    fun пауза_ограничена_сверху() {
        val policy = ReconnectPolicy(minDelayMillis = 1_000, maxDelayMillis = 10_000, backoffFactor = 3.0)

        repeat(10) { policy.onFailure(0) }

        assertEquals(10_000, policy.delayAfter())
    }

    /** После ожидания подключение разрешено. */
    @Test
    fun после_ожидания_подключение_разрешено() {
        val policy = ReconnectPolicy(minDelayMillis = 5_000)
        policy.onFailure(0)

        val decision = policy.decide(5_000)

        assertEquals(ReconnectDecision.ConnectNow, decision)
    }

    /** Успешное подключение сбрасывает счётчик неудач. */
    @Test
    fun успех_сбрасывает_счётчик() {
        val policy = ReconnectPolicy(minDelayMillis = 5_000)
        policy.onFailure(0)
        policy.onFailure(0)
        assertEquals(2, policy.failures)

        policy.onSuccess()

        assertEquals(0, policy.failures)
        assertEquals(0, policy.delayAfter())
        assertEquals(ReconnectDecision.ConnectNow, policy.decide(0))
    }

    /** После исчерпания попыток переподключение прекращается. */
    @Test
    fun попытки_исчерпываются() {
        val policy = ReconnectPolicy(minDelayMillis = 1_000, maxAttempts = 3)
        repeat(3) { policy.onFailure(0) }

        val decision = policy.decide(10_000_000)

        assertIs<ReconnectDecision.GiveUp>(decision)
        assertEquals(3, decision.attempts)
    }

    /** Некорректные параметры политики отвергаются. */
    @Test
    fun некорректные_параметры_отвергаются() {
        assertTrue(runCatching { ReconnectPolicy(minDelayMillis = 0) }.isFailure)
        assertTrue(
            runCatching { ReconnectPolicy(minDelayMillis = 10_000, maxDelayMillis = 1_000) }
                .isFailure,
        )
        assertTrue(runCatching { ReconnectPolicy(maxAttempts = 0) }.isFailure)
        assertTrue(runCatching { ReconnectPolicy(backoffFactor = 0.5) }.isFailure)
    }
}
