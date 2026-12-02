package io.github.yokitoki.zae.shared.domain

import kotlinx.serialization.Serializable

/**
 * Состояние туннеля.
 *
 * Набор состояний дискретный: UI показывает одно из них, а переходы между
 * ними разрешены только по правилам [TunnelState.canTransitionTo]. Это
 * защищает от невозможных последовательностей, например «подключено →
 * аутентификация».
 */
@Serializable
enum class TunnelState {
    /** Туннель не поднят, сессии нет. */
    IDLE,

    /** Идёт установка соединения с сервером. */
    CONNECTING,

    /** Сервер запросил учётные данные, ожидается ответ пользователя. */
    AUTHENTICATING,

    /** Туннель работает, трафик идёт через него. */
    CONNECTED,

    /** Идёт разрыв соединения. */
    DISCONNECTING,

    /** Соединение завершилось ошибкой. */
    ERROR,
    ;

    /** Признак активного туннеля: трафик идёт через него. */
    val isActive: Boolean get() = this == CONNECTED

    /** Признак состояния, в котором туннель ещё не работает. */
    val isSettled: Boolean get() = this == IDLE || this == ERROR
}

/**
 * Правила переходов между состояниями туннеля.
 *
 * Переходы описаны чистой функцией: их можно проверить перебором в тесте
 * без обращения к ядру и без пользовательского интерфейса.
 */
object TunnelStateMachine {

    /**
     * Допустимые переходы.
     *
     * Ключ — состояние, из которого выполняется переход, значение — состояния,
     * в которые переход разрешён.
     */
    private val allowed: Map<TunnelState, Set<TunnelState>> = mapOf(
        TunnelState.IDLE to setOf(TunnelState.CONNECTING, TunnelState.ERROR),
        TunnelState.CONNECTING to setOf(
            TunnelState.AUTHENTICATING,
            TunnelState.CONNECTED,
            TunnelState.DISCONNECTING,
            TunnelState.ERROR,
        ),
        TunnelState.AUTHENTICATING to setOf(
            TunnelState.CONNECTING,
            TunnelState.CONNECTED,
            TunnelState.DISCONNECTING,
            TunnelState.ERROR,
        ),
        TunnelState.CONNECTED to setOf(TunnelState.DISCONNECTING, TunnelState.ERROR),
        TunnelState.DISCONNECTING to setOf(TunnelState.IDLE, TunnelState.ERROR),
        TunnelState.ERROR to setOf(TunnelState.IDLE, TunnelState.CONNECTING),
    )

    /**
     * Разрешён ли переход из [from] в [to].
     *
     * Переход в то же состояние разрешён: ядро может прислать повторное
     * событие, не меняющее существа дела.
     */
    fun canTransition(from: TunnelState, to: TunnelState): Boolean =
        from == to || allowed[from].orEmpty().contains(to)

    /**
     * Выполняет переход, если он разрешён.
     *
     * @return новое состояние либо `null`, если переход недопустим.
     */
    fun transition(from: TunnelState, to: TunnelState): TunnelState? =
        if (canTransition(from, to)) to else null
}
