package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.TunnelState

/**
 * Событие ядра, приведённое к общему виду.
 *
 * Нативный слой отдаёт события по-разному: на Android — строками через
 * JNI, на macOS — полями IPC-ответа. Общий код работает с этой моделью,
 * поэтому различия транспортов не проникают в UI и в домен.
 */
sealed interface CoreEvent {

    /** Сессия сменила состояние. */
    data class StateChanged(val state: TunnelState) : CoreEvent

    /** Сервер запросил учётные данные. */
    data class AuthRequired(
        val challenge: String,
        val dynamic: Boolean,
        val wantsUsername: Boolean,
        val wantsPassword: Boolean,
        val isStatic: Boolean,
    ) : CoreEvent

    /** Строка журнала сессии. */
    data class Log(val message: String) : CoreEvent

    /** Обновились счётчики трафика. */
    data class Stats(val stats: TunnelStats) : CoreEvent

    /** Сессия завершилась ошибкой. */
    data class Failure(val message: String) : CoreEvent
}

/**
 * Драйвер ядра: тонкий порт к нативному слою.
 *
 * Реализации различаются по платформе, но контракт общий:
 * - Android — прямой вызов нативного кода через JNI;
 * - macOS — обращение к привилегированному помощнику по IPC.
 *
 * Драйвер не знает про UI: он только создаёт сессии, передаёт ответы на
 * запросы аутентификации и отдаёт события.
 */
interface CoreDriver {

    /**
     * Создаёт сессию и запускает подключение.
     *
     * @param profileId идентификатор профиля.
     * @param config текст конфигурации `.ovpn`.
     * @param maxAuthAttempts предел числа попыток ввода пароля; ноль — без
     *   ограничения.
     * @return идентификатор созданной сессии.
     */
    fun createSession(profileId: String, config: String, maxAuthAttempts: Int): String

    /** Останавливает сессию. */
    fun stopSession(sessionId: String)

    /** Передаёт логин и пароль. */
    fun provideCredentials(sessionId: String, username: String, password: String)

    /** Передаёт ответ на запрос аутентификации. */
    fun provideChallengeResponse(sessionId: String, response: String)

    /** Отменяет ожидание учётных данных. */
    fun cancelAuth(sessionId: String)

    /**
     * Забирает накопленные события сессии.
     *
     * Очередь ограничена: если события не забирают вовремя, самые старые
     * вытесняются, а счётчик потерь растёт.
     */
    fun pollEvents(sessionId: String): List<CoreEvent>

    /** Число событий, потерянных из-за переполнения очереди. */
    fun droppedEvents(sessionId: String): Long

    /** Текущее состояние сессии. */
    fun sessionState(sessionId: String): TunnelState

    /** Текущие счётчики трафика. */
    fun sessionStats(sessionId: String): TunnelStats

    /**
     * Идентификаторы всех активных сессий.
     *
     * Нужен для восстановления состояния интерфейса: после перезапуска
     * приложения туннель может продолжать работать.
     */
    fun activeSessionIds(): List<String>

    /**
     * Идентификатор профиля, с которым связана сессия.
     */
    fun sessionProfileId(sessionId: String): String?
}
