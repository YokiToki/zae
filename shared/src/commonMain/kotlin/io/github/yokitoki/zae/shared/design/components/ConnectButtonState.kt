package io.github.yokitoki.zae.shared.design.components

import io.github.yokitoki.zae.shared.domain.TunnelState

/**
 * Визуальное состояние круглой кнопки подключения.
 *
 * Это ровно четыре состояния, о которых говорит спецификация визуальной
 * обратной связи. Остальные состояния туннеля сводятся к ним, поэтому
 * внешний вид кнопки всегда выводится из [TunnelState] и не зависит от
 * локальных флагов интерфейса.
 */
enum class ConnectButtonVisualState {
    /** Покой: туннель не поднят. */
    IDLE,

    /** Идёт подключение. */
    CONNECTING,

    /** Туннель работает. */
    CONNECTED,

    /** Соединение завершилось ошибкой. */
    ERROR,
}

/**
 * Анимация круглой кнопки.
 */
enum class ConnectButtonAnimation {
    /** Анимации нет. */
    NONE,

    /** Мягкая пульсация кольца. */
    PULSE,

    /** Вращающийся дуг непрерывной работы. */
    SPINNING_ARC,

    /** Пульсирующий градиент («дыхание»). */
    BREATHE,

    /** Короткое покачивание при ошибке. */
    SHAKE,
}

/**
 * Описание состояния кнопки для программ экранного доступа.
 *
 * Отдельный тип нужен, чтобы соответствие «состояние → описание» проверялось
 * тестом без Compose-иерархии, а текст подставлялся уже в composable.
 */
enum class ConnectButtonDescription {
    /** Туннель отключён, кнопка подключает. */
    IDLE,

    /** Идёт подключение, кнопка отменяет его. */
    CONNECTING,

    /** Ожидается ввод учётных данных. */
    AUTHENTICATING,

    /** Туннель работает, кнопка отключает. */
    CONNECTED,

    /** Идёт отключение. */
    DISCONNECTING,

    /** Соединение завершилось ошибкой. */
    ERROR,
}

/**
 * Визуальное состояние кнопки по состоянию туннеля.
 *
 * @param state состояние туннеля.
 * @return визуальное состояние кнопки.
 */
fun TunnelState.toConnectButtonVisualState(): ConnectButtonVisualState =
    when (this) {
        TunnelState.IDLE -> ConnectButtonVisualState.IDLE
        TunnelState.CONNECTING,
        TunnelState.AUTHENTICATING,
        TunnelState.DISCONNECTING,
        -> ConnectButtonVisualState.CONNECTING

        TunnelState.CONNECTED -> ConnectButtonVisualState.CONNECTED
        TunnelState.ERROR -> ConnectButtonVisualState.ERROR
    }

/**
 * Описание кнопки для программ экранного доступа.
 *
 * @param state состояние туннеля.
 * @return вариант описания.
 */
fun TunnelState.toConnectButtonDescription(): ConnectButtonDescription =
    when (this) {
        TunnelState.IDLE -> ConnectButtonDescription.IDLE
        TunnelState.CONNECTING -> ConnectButtonDescription.CONNECTING
        TunnelState.AUTHENTICATING -> ConnectButtonDescription.AUTHENTICATING
        TunnelState.CONNECTED -> ConnectButtonDescription.CONNECTED
        TunnelState.DISCONNECTING -> ConnectButtonDescription.DISCONNECTING
        TunnelState.ERROR -> ConnectButtonDescription.ERROR
    }

/**
 * Анимация кнопки по состоянию туннеля и бюджету анимаций.
 *
 * Правила:
 * * `idle` — пульсация, но в режиме экономии энергии она отключается;
 * * `connecting` — вращающийся дуг, он остаётся даже в режиме экономии:
 *   без него не видно, что подключение идёт;
 * * `connected` — градиентное «дыхание», в режиме экономии отключается;
 * * `error` — короткое покачивание, оно остаётся: это разовый эффект,
 *   сообщающий о причине сбоя.
 *
 * @param state состояние туннеля.
 * @param reducedMotion признак ограниченного бюджета анимаций.
 * @return анимация, которую нужно воспроизвести.
 */
fun connectButtonAnimation(
    state: TunnelState,
    reducedMotion: Boolean,
): ConnectButtonAnimation =
    when (state.toConnectButtonVisualState()) {
        ConnectButtonVisualState.IDLE ->
            if (reducedMotion) ConnectButtonAnimation.NONE else ConnectButtonAnimation.PULSE

        ConnectButtonVisualState.CONNECTING -> ConnectButtonAnimation.SPINNING_ARC

        ConnectButtonVisualState.CONNECTED ->
            if (reducedMotion) ConnectButtonAnimation.NONE else ConnectButtonAnimation.BREATHE

        ConnectButtonVisualState.ERROR -> ConnectButtonAnimation.SHAKE
    }

/**
 * Действие кнопки по состоянию туннеля.
 *
 * @param state состояние туннеля.
 * @return `true`, если активация кнопки должна отключать туннель,
 *   `false` — если подключать.
 */
fun connectButtonDisconnects(state: TunnelState): Boolean =
    when (state) {
        TunnelState.IDLE -> false
        TunnelState.CONNECTING,
        TunnelState.AUTHENTICATING,
        TunnelState.CONNECTED,
        TunnelState.DISCONNECTING,
        -> true

        TunnelState.ERROR -> false
    }
