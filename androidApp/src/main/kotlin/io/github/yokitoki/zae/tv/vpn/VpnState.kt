package io.github.yokitoki.zae.tv.vpn

/**
 * Состояние VPN-соединения, доступное интерфейсу.
 *
 * Сервис VPN живёт дольше экрана: пользователь может закрыть приложение,
 * а соединение продолжит работать. Поэтому состояние хранится здесь, а не
 * в activity, и обновляется сервисом.
 *
 * Слушатели вызываются в потоке, который обновил состояние. Экран обязан
 * вернуться в поток интерфейса сам: состояние приходит и из потока ядра, и
 * из главного потока.
 */
object VpnState {

    /** Фаза соединения. */
    enum class Phase {
        /** Соединения нет. */
        Idle,

        /** Идёт первое подключение. */
        Connecting,

        /** Соединение установлено. */
        Connected,

        /** Соединение восстанавливается после обрыва. */
        Reconnecting,

        /** Подключение не удалось. */
        Failed,

        /** Разрешение VPN отозвано пользователем или системой. */
        Revoked,
    }

    /**
     * Снимок состояния.
     *
     * @param phase текущая фаза.
     * @param message пояснение для пользователя, если оно есть.
     * @param attempt номер попытки подключения.
     * @param droppedEvents число событий, потерянных из-за переполнения
     *   очереди событий.
     */
    data class Snapshot(
        val phase: Phase = Phase.Idle,
        val message: String? = null,
        val attempt: Int = 0,
        val droppedEvents: Long = 0,
    )

    /** Слушатель изменений состояния. */
    fun interface Listener {
        /** Состояние изменилось. */
        fun onChanged(snapshot: Snapshot)
    }

    private val lock = Any()
    private val listeners = mutableListOf<Listener>()
    private var current = Snapshot()

    /** Текущее состояние. */
    fun snapshot(): Snapshot = synchronized(lock) { current }

    /** Добавляет слушателя и сразу сообщает ему текущее состояние. */
    fun addListener(listener: Listener) {
        val snapshot = synchronized(lock) {
            listeners.add(listener)
            current
        }
        listener.onChanged(snapshot)
    }

    /** Убирает слушателя. */
    fun removeListener(listener: Listener) {
        synchronized(lock) { listeners.remove(listener) }
    }

    /**
     * Обновляет состояние и сообщает об этом слушателям.
     *
     * @param snapshot новое состояние.
     */
    fun update(snapshot: Snapshot) {
        val copy = synchronized(lock) {
            current = snapshot
            listeners.toList()
        }
        copy.forEach { it.onChanged(snapshot) }
    }

    /**
     * Обновляет состояние, сохраняя текущие поля, которые не заданы.
     *
     * @param phase новая фаза.
     * @param message пояснение для пользователя.
     */
    fun update(phase: Phase, message: String? = null) {
        val snapshot = synchronized(lock) { current }
        update(snapshot.copy(phase = phase, message = message))
    }
}
