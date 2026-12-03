package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.app.ZaeAppContainer
import io.github.yokitoki.zae.shared.discovery.DeviceDiscovery
import io.github.yokitoki.zae.shared.discovery.DiscoveredDevice
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelSession
import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadFailure
import io.github.yokitoki.zae.shared.settings.AppSettings
import io.github.yokitoki.zae.shared.ui.state.PairingScreenState
import io.github.yokitoki.zae.shared.ui.state.ProfilesScreenState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Состояние выбора в интерфейсе macOS.
 *
 * @property selectedProfileId выбранный профиль.
 * @property selectedSessionId выбранный туннель: он считается активным
 *   в подробной панели.
 */
data class DesktopUiState(
    val selectedProfileId: ProfileId? = null,
    val selectedSessionId: SessionId? = null,
)

/**
 * Контроллер настольного интерфейса macOS.
 *
 * Общий `:shared` описывает один активный туннель, а на macOS туннелей
 * может быть несколько: один полный и несколько раздельных. Контроллер
 * держит выбор пользователя (профиль и активный туннель) и выполняет
 * действия над сессиями.
 *
 * Все состояния публикуются через [StateFlow]: контроллер вызывается и из
 * интерфейса Compose, и из меню в menu bar (с другого потока), поэтому
 * изменяемое состояние не хранится в snapshot-состоянии Compose.
 *
 * @param container сборка общего кода приложения.
 * @param scope область корутин приложения.
 * @param discovery обнаружение соседних устройств.
 */
class DesktopAppController(
    private val container: ZaeAppContainer,
    private val scope: CoroutineScope,
    discovery: DeviceDiscovery,
) {

    /** Сессии туннелей: источник состояния списка. */
    val sessions: StateFlow<List<TunnelSession>> = container.connectionHolder.sessions

    /** Профили и выбранный профиль. */
    val profilesState: StateFlow<ProfilesScreenState> = container.profilesHolder.state

    /** Текст последней ошибки (в том числе об отказе второго full-tunnel). */
    val errorMessage: StateFlow<String?> = container.connectionHolder.errorMessage

    /** Настройки приложения: kill switch и автоподключение. */
    val settings: StateFlow<AppSettings> = container.settingsHolder.settings

    /** Состояние экрана сопряжения. */
    val pairingState: StateFlow<PairingScreenState> = container.pairingHolder.state

    /** Найденные в сети устройства. */
    val discoveredDevices: StateFlow<List<DiscoveredDevice>> = discovery.devices

    /** Управление обнаружением на экране сопряжения. */
    private val pairingController = DesktopPairingController(
        discovery = discovery,
        scope = scope,
        displayName = desktopDeviceDisplayName(),
    )

    private val _uiState = MutableStateFlow(DesktopUiState())

    /** Состояние выбора пользователя. */
    val uiState: StateFlow<DesktopUiState> = _uiState.asStateFlow()

    /**
     * Включает или выключает kill switch.
     *
     * @param enabled блокировать ли трафик при обрыве туннеля.
     */
    fun setKillSwitch(enabled: Boolean) {
        container.settingsHolder.setKillSwitch(enabled)
    }

    /**
     * Включает или выключает автоподключение.
     *
     * @param enabled подключаться ли при запуске.
     */
    fun setAutoConnect(enabled: Boolean) {
        container.settingsHolder.setAutoConnect(enabled)
    }

    /**
     * Выбирает профиль.
     *
     * @param profileId идентификатор профиля; `null` снимает выбор.
     */
    fun selectProfile(profileId: ProfileId?) {
        _uiState.value = _uiState.value.copy(selectedProfileId = profileId)
    }

    /**
     * Выбирает активный туннель.
     *
     * @param sessionId идентификатор сессии; `null` снимает выбор.
     */
    fun selectSession(sessionId: SessionId?) {
        _uiState.value = _uiState.value.copy(selectedSessionId = sessionId)
    }

    /**
     * Возвращает туннель, показанный в подробной панели.
     *
     * Приоритет у выбранного пользователем туннеля, затем у первого
     * работающего, затем у первого известного.
     */
    fun activeSession(
        sessions: List<TunnelSession> = this.sessions.value,
        uiState: DesktopUiState = _uiState.value,
    ): TunnelSession? = selectActiveSession(sessions, uiState.selectedSessionId)

    /**
     * Возвращает профиль активного туннеля.
     */
    fun activeProfile(
        sessions: List<TunnelSession> = this.sessions.value,
        uiState: DesktopUiState = _uiState.value,
        profiles: ProfilesScreenState = profilesState.value,
    ): Profile? {
        val session = activeSession(sessions, uiState) ?: return selectedProfile(profiles)
        return profiles.profiles.firstOrNull { it.id == session.profileId }
            ?: selectedProfile(profiles)
    }

    /**
     * Возвращает выбранный профиль.
     */
    fun selectedProfile(profiles: ProfilesScreenState = profilesState.value): Profile? =
        resolveProfile(profiles.profiles, _uiState.value.selectedProfileId)

    /**
     * Перечитывает список профилей из хранилища.
     */
    fun refreshProfiles() {
        container.profilesHolder.refresh()
    }

    /**
     * Запускает обнаружение соседних устройств.
     *
     * Вызывается при открытии экрана сопряжения.
     */
    fun startPairingDiscovery() {
        pairingController.start()
    }

    /**
     * Останавливает обнаружение соседних устройств.
     *
     * Вызывается при уходе с экрана сопряжения: оставленная подписка
     * mDNS продолжает держать сетевой трафик.
     */
    fun stopPairingDiscovery() {
        pairingController.stop()
    }

    /**
     * Обновляет список найденных устройств в состоянии экрана.
     *
     * @param devices найденные устройства.
     */
    fun setDiscoveredDevices(devices: List<DiscoveredDevice>) {
        container.pairingHolder.setDiscoveredDevices(devices)
    }

    /**
     * Отзывает сопряжённое устройство.
     *
     * @param deviceId идентификатор устройства.
     */
    fun revokePairedDevice(deviceId: String) {
        container.pairingHolder.revoke(deviceId)
    }

    /**
     * Удаляет устройство из списка сопряжённых.
     *
     * @param deviceId идентификатор устройства.
     */
    fun removePairedDevice(deviceId: String) {
        container.pairingHolder.remove(deviceId)
    }

    /**
     * Отменяет текущую операцию сопряжения.
     */
    fun cancelPairing() {
        container.pairingHolder.cancel()
    }

    /**
     * Показывает код сопряжения.
     *
     * @param code шестизначный код сопряжения.
     * @param statusText пояснение текущего состояния.
     */
    fun showPairingCode(code: String, statusText: String?) {
        container.pairingHolder.startPairing(statusText = statusText)
        container.pairingHolder.showCode(code)
    }

    /**
     * Включает или выключает IPv6 для профиля.
     *
     * Настройка хранится в метаданных профиля и применяется при
     * следующем подключении. В полном туннеле IPv6 остаётся
     * заблокированным: там он всё равно ушёл бы мимо туннеля.
     *
     * @param profileId идентификатор профиля.
     * @param allowed разрешить ли IPv6.
     */
    /**
     * Импортирует конфигурацию с диска.
     *
     * Файл читается вне UI-потока, а содержимое передаётся общему
     * конвейеру импорта: правила допустимости проверяет он, а не
     * настольный код.
     *
     * @param file файл конфигурации.
     */
    fun importProfileFromDisk(file: java.io.File?) {
        scope.launch {
            when (val prepared = DesktopProfileImporter.prepare(file)) {
                is DesktopImportResult.Ready ->
                    container.profilesHolder.importProfile(prepared.suggestedName, prepared.content)

                is DesktopImportResult.Rejected ->
                    _importError.value = prepared.reason

                // Файл не выбран: пользователь закрыл диалог, состояние
                // профилей не меняется.
                null -> Unit
            }
        }
    }

    /**
     * Текст последней ошибки импорта с диска.
     *
     * Отдельно от ошибок подключения: отказ импорта не связан с туннелем,
     * и показывать его нужно рядом с действием импорта.
     */
    private val _importError = MutableStateFlow<OvpnFileReadFailure?>(null)

    /** Причина последнего отказа импорта с диска. */
    val importError: StateFlow<OvpnFileReadFailure?> = _importError.asStateFlow()

    /**
     * Сбрасывает сообщение об отказе импорта.
     */
    fun clearImportError() {
        _importError.value = null
    }

    /**
     * Удаляет конфигурацию.
     *
     * Если по профилю идёт подключение, туннель сначала останавливается:
     * удалённая конфигурация не должна оставаться в памяти ядра.
     *
     * @param profileId конфигурация, которую удаляют.
     */
    fun deleteProfile(profileId: ProfileId) {
        val session = sessions.value.firstOrNull { it.profileId == profileId }
        if (session != null) {
            disconnect(session.id)
        }
        container.profilesHolder.deleteProfile(profileId)
    }

    fun setIpv6Allowed(profileId: ProfileId, allowed: Boolean) {
        container.profilesHolder.setIpv6Allowed(profileId, allowed)
    }

    /**
     * Подключает профиль.
     *
     * Проверка «не более одного полного туннеля» выполняется доменом:
     * при отказе она попадает в текст ошибки, а работающие туннели не
     * затрагиваются.
     *
     * @param profile профиль подключения.
     */
    fun connect(profile: Profile) {
        selectProfile(profile.id)
        container.connectionHolder.connect(profile)
    }

    /**
     * Отключает указанную сессию.
     *
     * @param sessionId идентификатор сессии.
     */
    fun disconnect(sessionId: SessionId) {
        scope.launch {
            runCatching { container.engine.disconnect(sessionId) }
        }
        if (_uiState.value.selectedSessionId == sessionId) {
            _uiState.value = _uiState.value.copy(selectedSessionId = null)
        }
    }

    /**
     * Возвращает имя профиля по идентификатору.
     *
     * @param profileId идентификатор профиля.
     * @return имя профиля либо `null`, если профиль неизвестен.
     */
    fun profileNameOf(profileId: ProfileId): String? =
        profilesState.value.profiles.firstOrNull { it.id == profileId }?.name

    /**
     * Отключает все туннели и ждёт завершения.
     *
     * Используется при выходе из приложения: туннели должны быть
     * остановлены до того, как процесс приложения исчезнет.
     */
    suspend fun disconnectAllNow() {
        shutdownOrder(sessions.value).forEach { session ->
            runCatching { container.engine.disconnect(session.id) }
        }
        _uiState.value = _uiState.value.copy(selectedSessionId = null)
    }

    /**
     * Отключает все туннели в безопасном порядке: сначала раздельные,
     * затем полный. Так маршруты и DNS не остаются без владельца.
     */
    fun disconnectAll() {
        val ordered = shutdownOrder(sessions.value)
        scope.launch {
            ordered.forEach { session ->
                runCatching { container.engine.disconnect(session.id) }
            }
        }
        _uiState.value = _uiState.value.copy(selectedSessionId = null)
    }

    /**
     * Переключает основное действие: подключение или отключение.
     *
     * Поведение совпадает с нажатием кнопки мышью: если туннель работает,
     * он отключается, иначе подключается выбранный профиль.
     */
    fun toggleConnection() {
        val busy = sessions.value.firstOrNull { it.isOccupyingSlot }
        if (busy != null) {
            disconnect(busy.id)
            return
        }
        val profile = selectedProfile() ?: return
        connect(profile)
    }

    /**
     * Приводит выбор в соответствие с текущим списком сессий.
     *
     * Вызван после подключения и отключения: если выбранный туннель исчез,
     * активным становится первый работающий.
     *
     * @param sessions текущие сессии.
     */
    fun syncSelection(sessions: List<TunnelSession> = this.sessions.value) {
        val current = _uiState.value
        val sessionAlive = sessions.any { it.id == current.selectedSessionId }
        if (sessionAlive) {
            return
        }
        val fallback = sessions.firstOrNull { it.state.isActive }?.id
        _uiState.value = current.copy(selectedSessionId = fallback)
    }

    /**
     * Возвращает порядок отключения: раздельные туннели идут первыми.
     *
     * Профиль, которого нет в списке, считается полным: такой туннель
     * отключается последним, чтобы не оставить маршруты без раздельного
     * владельца.
     */
    private fun shutdownOrder(sessions: List<TunnelSession>): List<TunnelSession> =
        shutdownOrder(sessions, profilesState.value.profiles)
}
