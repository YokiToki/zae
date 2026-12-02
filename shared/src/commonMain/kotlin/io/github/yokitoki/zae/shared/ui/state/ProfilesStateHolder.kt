package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.ovpn.ImportResult
import io.github.yokitoki.zae.shared.ovpn.Ipv6TogglePolicy
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import io.github.yokitoki.zae.shared.ovpn.ProfileMetadataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Состояние экрана профилей.
 *
 * Экраны обеих платформ читают одно и то же состояние: различается только
 * раскладка.
 *
 * @property profiles список профилей в порядке отображения.
 * @property selectedProfileId выбранный профиль.
 * @property isBusy выполняется длительная операция.
 * @property errorMessage текст последней ошибки.
 */
data class ProfilesScreenState(
    val profiles: List<Profile> = emptyList(),
    val selectedProfileId: ProfileId? = null,
    val isBusy: Boolean = false,
    val errorMessage: String? = null,
) {
    /** Профили для отображения: выбранный — первым. */
    val orderedProfiles: List<Profile>
        get() = if (selectedProfileId == null) {
            profiles
        } else {
            profiles.sortedByDescending { it.id == selectedProfileId }
        }

    /** Признак пустого списка. */
    val isEmpty: Boolean get() = profiles.isEmpty()
}

/**
 * State holder экрана профилей.
 *
 * Логика экрана живёт здесь, а не в платформенных модулях: обе платформы
 * вызывают одни и те же действия и получают одно и то же состояние.
 *
 * @param importer операции над профилями.
 * @param metadataStore хранилище метаданных.
 * @param scope область корутин, в которой выполняются действия.
 */
class ProfilesStateHolder(
    private val importer: ProfileImporter,
    private val metadataStore: ProfileMetadataStore,
    private val scope: CoroutineScope,
) {

    private val _state = MutableStateFlow(ProfilesScreenState())
    val state: StateFlow<ProfilesScreenState> = _state.asStateFlow()

    private val mutex = Mutex()

    /**
     * Перечитывает список профилей из хранилища.
     */
    fun refresh() {
        scope.launch {
            val profiles = mutex.withLock {
                metadataStore.all().map { metadata ->
                    Profile(
                        metadata = metadata,
                        configPath = importer.configFileName(metadata.id),
                    )
                }
            }
            _state.value = _state.value.copy(
                profiles = profiles,
                selectedProfileId = _state.value.selectedProfileId
                    ?.takeIf { id -> profiles.any { it.id == id } },
            )
        }
    }

    /**
     * Импортирует конфигурацию из файла.
     *
     * @param suggestedName имя профиля, если в конфигурации нет `name`.
     * @param content содержимое файла `.ovpn`.
     */
    fun importProfile(suggestedName: String, content: String) {
        scope.launch {
            _state.value = _state.value.copy(isBusy = true, errorMessage = null)
            val result = mutex.withLock { importer.import(suggestedName, content) }
            when (result) {
                is ImportResult.Success -> {
                    refresh()
                    _state.value = _state.value.copy(
                        isBusy = false,
                        selectedProfileId = result.profile.id,
                    )
                }

                is ImportResult.Failure -> {
                    _state.value = _state.value.copy(
                        isBusy = false,
                        errorMessage = result.error.detail,
                    )
                }
            }
        }
    }

    /**
     * Переименовывает профиль.
     */
    fun renameProfile(profileId: ProfileId, newName: String) {
        scope.launch {
            val result = mutex.withLock { importer.rename(profileId, newName) }
            if (result is ImportResult.Failure) {
                _state.value = _state.value.copy(errorMessage = result.error.detail)
            } else {
                refresh()
            }
        }
    }

    /**
     * Удаляет профиль.
     */
    fun deleteProfile(profileId: ProfileId) {
        scope.launch {
            val result = mutex.withLock { importer.delete(profileId) }
            if (result is ImportResult.Failure) {
                _state.value = _state.value.copy(errorMessage = result.error.detail)
            } else {
                _state.value = _state.value.copy(selectedProfileId = null)
                refresh()
            }
        }
    }

    /**
     * Включает или выключает IPv6 для профиля.
     *
     * Настройка сохраняется в метаданных профиля и сразу вступает в
     * силу: политика IPv6 подставляется в конфигурацию при следующем
     * подключении. В полном туннеле IPv6 остаётся заблокированным
     * независимо от запроса.
     *
     * @param profileId идентификатор профиля.
     * @param allowed разрешить ли IPv6.
     */
    fun setIpv6Allowed(profileId: ProfileId, allowed: Boolean) {
        scope.launch {
            val updated = mutex.withLock {
                val metadata = metadataStore.find(profileId) ?: return@withLock null
                val next = Ipv6TogglePolicy.withIpv6(metadata, allowed)
                metadataStore.save(next)
                next
            }
            if (updated == null) {
                return@launch
            }
            _state.value = _state.value.copy(errorMessage = null)
            refresh()
        }
    }

    /**
     * Переключает IPv6 для профиля.
     *
     * @param profileId идентификатор профиля.
     */
    fun toggleIpv6(profileId: ProfileId) {
        scope.launch {
            val metadata = mutex.withLock {
                metadataStore.find(profileId) ?: return@withLock null
            } ?: return@launch
            setIpv6Allowed(profileId, !metadata.ipv6Allowed)
        }
    }

    /**
     * Выбирает профиль.
     */
    fun selectProfile(profileId: ProfileId) {
        _state.value = _state.value.copy(selectedProfileId = profileId)
    }

    /**
     * Сбрасывает текст ошибки.
     */
    fun dismissError() {
        _state.value = _state.value.copy(errorMessage = null)
    }
}
