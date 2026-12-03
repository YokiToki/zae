package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.settings.AppSettings
import io.github.yokitoki.zae.shared.settings.AppSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * State holder настроек приложения.
 *
 * Настройки читаются один раз при запуске и сохраняются при каждом
 * изменении: экран настроек и код, который пользуется настройками, видят
 * одно и то же состояние.
 *
 * @param store хранилище настроек.
 * @param scope область корутин, в которой выполняются действия.
 */
class AppSettingsStateHolder(
    private val store: AppSettingsStore,
    private val scope: CoroutineScope,
) {

    private val _settings = MutableStateFlow(AppSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    init {
        refresh()
    }

    /**
     * Перечитывает настройки из хранилища.
     */
    fun refresh() {
        scope.launch {
            _settings.value = store.load()
        }
    }

    /**
     * Включает или выключает kill switch.
     *
     * @param enabled блокировать ли трафик при обрыве туннеля.
     */
    fun setKillSwitch(enabled: Boolean) {
        update { it.copy(killSwitch = enabled) }
    }

    /**
     * Включает или выключает автоподключение.
     *
     * @param enabled подключаться ли при запуске.
     */
    fun setAutoConnect(enabled: Boolean) {
        update { it.copy(autoConnect = enabled) }
    }

    /**
     * Сохраняет изменённые настройки.
     *
     * @param transform изменение настроек.
     */
    private fun update(transform: (AppSettings) -> AppSettings) {
        scope.launch {
            val next = transform(_settings.value)
            store.save(next)
            _settings.value = next
        }
    }
}
