package io.github.yokitoki.zae.tv.native

/**
 * Мост к нативному ядру ZAE (libzae.so).
 *
 * Нативная часть реализует один и тот же контракт на всех платформах:
 * создание сессии, передача учётных данных, опрос событий и статистики.
 * Обратные вызовы [protectSocket] и [createTunnelInterface] ядро
 * использует, чтобы исключить транспортный сокет из маршрутизации через
 * VPN и создать тун-интерфейс по разобранным push-опциям.
 */
object ZaeNative {

    init {
        System.loadLibrary("zae")
        nativeInit()
    }

    /** Версия нативного слоя. */
    @JvmStatic
    external fun nativeVersion(): String

    /** Регистрирует класс для обратных вызовов ядра. */
    @JvmStatic
    external fun nativeInit()

    /**
     * Создаёт сессию и запускает подключение.
     *
     * Тун-интерфейс ядро создаёт само через [createTunnelInterface]: к этому
     * моменту push-опции сервера уже разобраны, и платформенный слой получает
     * готовую конфигурацию туннеля.
     *
     * @param profileId идентификатор профиля.
     * @param config текст профиля `.ovpn`.
     * @param maxAuthAttempts предел числа неудачных попыток ввода пароля.
     *   Ноль означает без ограничения.
     * @return идентификатор созданной сессии.
     */
    @JvmStatic
    external fun createSession(profileId: String, config: String, maxAuthAttempts: Int): String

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

    /**
     * Счётчики трафика.
     *
     * Порядок значений: входящие байты, исходящие байты, входящие пакеты,
     * исходящие пакеты, длительность соединения в секундах.
     */
    @JvmStatic
    external fun sessionStats(sessionId: String): LongArray

    /**
     * Счётчики транспорта: канала до сервера.
     *
     * Порядок значений: входящие байты, исходящие байты, входящие пакеты,
     * исходящие пакеты, миллисекунды с последнего пакета, полученного от
     * сервера. Последнее значение отрицательное, пока сервер не прислал ни
     * одного пакета либо ядро не может его определить.
     *
     * В отличие от [sessionStats] сюда входит управляющий канал: по этим
     * счётчикам видно, что сервер перестал отвечать, даже когда трафик
     * туннеля идёт только в одну сторону.
     */
    @JvmStatic
    external fun sessionTransportStats(sessionId: String): LongArray

    /** Забирает накопленные события сессии и очищает очередь. */
    @JvmStatic
    external fun pollEvents(sessionId: String): Array<String>

    /**
     * Число событий сессии, потерянных из-за переполнения очереди.
     *
     * Очередь событий ограничена: если потребитель отстаёт, самые старые
     * события вытесняются. Счётчик показывает, что часть событий не
     * дошла до приложения.
     */
    @JvmStatic
    external fun droppedEvents(sessionId: String): Long

    /**
     * Вызывается ядром из своего потока, когда нужно исключить сокет
     * транспорта из маршрутизации через VPN.
     */
    @JvmStatic
    fun protectSocket(fd: Int): Boolean = SocketProtector.protect(fd)

    /**
     * Сообщает ядру, готов ли платформенный слой защищать сокеты.
     *
     * Транспортный сокет ядро создаёт раньше тун-интерфейса, поэтому
     * защита в этот момент может быть ещё недоступна.
     */
    @JvmStatic
    fun socketProtectorReady(): Boolean = SocketProtector.isReady()

    /**
     * Вызывается ядром из своего потока, когда разобранная конфигурация
     * туннеля готова и нужно создать интерфейс.
     *
     * @param config конфигурация туннеля в JSON.
     * @return дескриптор интерфейса или -1 при ошибке.
     */
    @JvmStatic
    fun createTunnelInterface(config: String): Int = TunnelFactory.create(config)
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

    /** Готов ли платформенный слой защищать сокеты. */
    fun isReady(): Boolean = protector != null

    /** Защищает дескриптор сокета от маршрутизации через VPN. */
    fun protect(fd: Int): Boolean = protector?.invoke(fd) ?: false
}
