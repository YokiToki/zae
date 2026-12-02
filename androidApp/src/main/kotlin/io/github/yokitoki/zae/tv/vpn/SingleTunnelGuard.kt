package io.github.yokitoki.zae.tv.vpn

/**
 * Ошибка: система уже держит один VPN-туннель.
 *
 * Android разрешает приложению держать только один системный туннель:
 * второй интерфейс не поднимется, а первый продолжит работать. Поэтому
 * второе подключение отклоняется типизированной ошибкой, а не молча
 * заменяет собой работающий туннель.
 *
 * @property activeSessionId сессия уже работающего туннеля, если она есть.
 */
class SingleSystemTunnelError(
    val activeSessionId: String?,
) : IllegalStateException(
    if (activeSessionId.isNullOrBlank()) {
        "Системный туннель уже работает: второй VPN-туннель запустить нельзя"
    } else {
        "Системный туннель уже работает (сессия $activeSessionId): " +
            "второй VPN-туннель запустить нельзя"
    },
)

/**
 * Реестр единственного системного туннеля Android.
 *
 * Реестр отвечает за один инвариант: одновременно поднят не более одного
 * системного туннеля. Проверка живёт в платформенном слое, потому что
 * ограничение системное: общее правило «не более одного полного туннеля»
 * допускает раздельные туннели, а Android — нет.
 *
 * Реестр чистый: он не знает ни о ядре, ни об интерфейсе, поэтому его
 * поведение проверяется обычным модульным тестом.
 */
class SingleTunnelGuard {

    private val lock = Any()

    /** Идентификатор сессии работающего туннеля. */
    private var active: String? = null

    /** Сессия работающего туннеля, если он есть. */
    val activeSessionId: String? get() = synchronized(lock) { active }

    /** Работает ли сейчас системный туннель. */
    val isActive: Boolean get() = synchronized(lock) { active != null }

    /**
     * Проверяет, можно ли начинать новый туннель.
     *
     * @throws SingleSystemTunnelError если туннель уже работает.
     */
    fun requireAvailable() {
        val current = synchronized(lock) { active }
        if (current != null) {
            throw SingleSystemTunnelError(current)
        }
    }

    /**
     * Занимает единственный слот туннеля.
     *
     * @param sessionId идентификатор новой сессии.
     * @throws SingleSystemTunnelError если туннель уже работает: работающий
     *   туннель при этом не трогается.
     */
    fun acquire(sessionId: String) {
        synchronized(lock) {
            val current = active
            if (current != null && current != sessionId) {
                throw SingleSystemTunnelError(current)
            }
            active = sessionId
        }
    }

    /**
     * Освобождает слот туннеля.
     *
     * @param sessionId сессия, которая перестала работать. Освобождает слот
     *   только та сессия, которая его занимала: чужая сессия не должна
     *   снимать работающий туннель.
     */
    fun release(sessionId: String) {
        synchronized(lock) {
            if (active == sessionId) {
                active = null
            }
        }
    }

    /** Сбрасывает состояние реестра. */
    fun reset() {
        synchronized(lock) { active = null }
    }

    companion object {

        /**
         * Общий экземпляр реестра.
         *
         * Экземпляр один на процесс: и драйвер ядра, и VPN-сервис должны
         * видеть один и тот же туннель, иначе проверка «второй туннель
         * не запускать» обойдётся.
         */
        val shared = SingleTunnelGuard()
    }
}
