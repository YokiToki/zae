package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.TunnelState

/**
 * Переводит числовое состояние нативного слоя в состояние приложения.
 *
 * Значения совпадают с порядком состояний нативного слоя
 * (`zae::core::SessionState` и `zae::ipc::SessionStateKind`), поэтому
 * адаптеры не переупорядочивают их при преобразовании.
 */
fun Int.toTunnelState(): TunnelState = when (this) {
    0 -> TunnelState.IDLE
    1 -> TunnelState.CONNECTING
    2 -> TunnelState.CONNECTED
    3 -> TunnelState.DISCONNECTING
    4 -> TunnelState.ERROR
    else -> TunnelState.IDLE
}
