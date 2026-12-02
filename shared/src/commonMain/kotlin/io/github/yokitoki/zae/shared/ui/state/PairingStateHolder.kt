package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.discovery.DiscoveredDevice
import io.github.yokitoki.zae.shared.pairing.DeviceRevocationChecker
import io.github.yokitoki.zae.shared.pairing.PairedDevice
import io.github.yokitoki.zae.shared.pairing.PairedDeviceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Состояние экрана сопряжения устройств.
 *
 * @property devices найденные устройства в сети.
 * @property pairedDevices сопряжённые устройства.
 * @property code сопряжения в виде готовой к отображению строки.
 * @property isPairing идёт ли сопряжение.
 * @property statusText пояснение текущего состояния.
 * @property errorMessage текст последней ошибки.
 */
data class PairingScreenState(
    val devices: List<DiscoveredDevice> = emptyList(),
    val pairedDevices: List<PairedDevice> = emptyList(),
    val code: String? = null,
    val isPairing: Boolean = false,
    val statusText: String? = null,
    val errorMessage: String? = null,
)

/**
 * State holder экрана сопряжения.
 *
 * @param store хранилище сопряжённых устройств.
 * @param revocationChecker проверка отзыва.
 * @param scope область корутин, в которой выполняются действия.
 */
class PairingStateHolder(
    private val store: PairedDeviceStore,
    private val revocationChecker: DeviceRevocationChecker,
    private val scope: CoroutineScope,
    private val clock: () -> Long = { 0L },
) {

    private val _state = MutableStateFlow(PairingScreenState())
    val state: StateFlow<PairingScreenState> = _state.asStateFlow()

    private val mutex = Mutex()

    /**
     * Перечитывает список сопряжённых устройств.
     */
    fun refresh() {
        scope.launch {
            val devices = mutex.withLock { store.all() }
            _state.value = _state.value.copy(pairedDevices = devices)
        }
    }

    /**
     * Обновляет список найденных устройств.
     */
    fun setDiscoveredDevices(devices: List<DiscoveredDevice>) {
        _state.value = _state.value.copy(devices = devices)
    }

    /**
     * Показывает код сопряжения.
     *
     * Код отображается крупным шрифтом: пользователь вводит его на
     * другом устройстве, поэтому цифры должны читаться без напряжения.
     */
    fun showCode(code: String) {
        _state.value = _state.value.copy(
            code = code,
            isPairing = true,
            errorMessage = null,
        )
    }

    /**
     * Отмечает начало сопряжения.
     */
    fun startPairing(statusText: String? = null) {
        _state.value = _state.value.copy(
            isPairing = true,
            statusText = statusText,
            errorMessage = null,
        )
    }

    /**
     * Отмечает успешное сопряжение.
     *
     * @param deviceId идентификатор сопряжённого устройства.
     * @param displayName имя устройства.
     */
    fun pairSucceeded(deviceId: String, displayName: String) {
        scope.launch {
            mutex.withLock {
                store.save(
                    PairedDevice(
                        deviceId = deviceId,
                        displayName = displayName,
                        pairedAt = clock(),
                    ),
                )
            }
            _state.value = _state.value.copy(
                code = null,
                isPairing = false,
                statusText = null,
                errorMessage = null,
            )
            refresh()
        }
    }

    /**
     * Отмечает ошибку сопряжения.
     */
    fun reportError(message: String) {
        _state.value = _state.value.copy(
            code = null,
            isPairing = false,
            statusText = null,
            errorMessage = message,
        )
    }

    /**
     * Сбрасывает текст ошибки.
     */
    fun dismissError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    /**
     * Отзывает устройство.
     *
     * После отзыва устройство не сможет начать сопряжение: проверка
     * отзыва выполняется до установки защищённого канала.
     *
     * @param deviceId идентификатор устройства.
     */
    fun revoke(deviceId: String) {
        scope.launch {
            mutex.withLock { store.revoke(deviceId, clock()) }
            refresh()
        }
    }

    /**
     * Удаляет устройство из списка.
     */
    fun remove(deviceId: String) {
        scope.launch {
            mutex.withLock { store.delete(deviceId) }
            refresh()
        }
    }

    /**
     * Отменяет текущую операцию сопряжения.
     */
    fun cancel() {
        _state.value = _state.value.copy(
            code = null,
            isPairing = false,
            statusText = null,
        )
    }

    /**
     * Проверяет, что устройство не отозвано.
     */
    fun isRevoked(deviceId: String): Boolean = !revocationChecker.isAllowed(deviceId)
}
