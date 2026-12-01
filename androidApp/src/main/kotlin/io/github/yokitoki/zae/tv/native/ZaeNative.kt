package io.github.yokitoki.zae.tv.native

/**
 * Мост к нативному ядру ZAE (libzae.so).
 *
 * Нативная часть реализует один и тот же контракт на всех платформах:
 * создание сессии, передача учётных данных, опрос событий и статистики.
 * Обратный вызов [protectSocket] ядро использует, чтобы исключить
 * транспортный сокет из маршрутизации через сам VPN.
 */
object ZaeNative {

    init {
        System.loadLibrary("zae")
        nativeInit()
    }

    /** Версия нативного слоя. */
    @JvmStatic
    external fun nativeVersion(): String

    /** Регистрирует класс для обратного вызова [protectSocket]. */
    @JvmStatic
    external fun nativeInit()

    /**
     * Создаёт сессию и запускает подключение.
     *
     * @param profileId идентификатор профиля.
     * @param config текст профиля `.ovpn`.
     * @param tunFd дескриптор тун-интерфейса или -1, если ядро создаёт его само.
     * @return идентификатор созданной сессии.
     */
    @JvmStatic
    external fun createSession(profileId: String, config: String, tunFd: Int): String

    /** Останавливает сессию. */
    @JvmStatic
    external fun stopSession(sessionId: String)

    /** Передаёт логин и пароль. */
    @JvmStatic
    external fun provideCredentials(sessionId: String, username: String, password: String)

    /** Передаёт ответ на challenge. */
    @JvmStatic
    external fun provideChallengeResponse(sessionId: String, response: String)

    /** Отменяет ожидание учётных данных. */
    @JvmStatic
    external fun cancelAuth(sessionId: String)

    /** Текущее состояние сессии. */
    @JvmStatic
    external fun sessionState(sessionId: String): Int

    /** Счётчики трафика: [bytesIn, bytesOut]. */
    @JvmStatic
    external fun sessionStats(sessionId: String): LongArray

    /** Забирает накопленные события сессии и очищает очередь. */
    @JvmStatic
    external fun pollEvents(sessionId: String): Array<String>

    /**
     * Вызывается ядром из своего потока, когда нужно исключить сокет
     * транспорта из маршрутизации через VPN.
     */
    @JvmStatic
    fun protectSocket(fd: Int): Boolean = SocketProtector.protect(fd)
}

/**
 * Защита транспортных сокетов.
 *
 * Реализацию подставляет [io.github.yokitoki.zae.tv.vpn.ZaeVpnService]:
 * пока сервис не запущен, защита недоступна и сокет считается
 * не защищённым.
 */
object SocketProtector {

    @Volatile
    private var protector: ((Int) -> Boolean)? = null

    /** Устанавливает функцию защиты сокета. */
    fun install(protector: (Int) -> Boolean) {
        this.protector = protector
    }

    /** Убирает функцию защиты сокета. */
    fun remove() {
        protector = null
    }

    /** Защищает дескриптор сокета от маршрутизации через VPN. */
    fun protect(fd: Int): Boolean = protector?.invoke(fd) ?: false
}
