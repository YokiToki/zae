package io.github.yokitoki.zae.shared.settings

/**
 * Настройки приложения.
 *
 * Набор небольшой и не меняет поведение ядра: переключатели влияют на
 * то, как приложение ведёт себя на верхнем уровне — блокировать ли трафик
 * при обрыве туннеля и подключаться ли автоматически.
 *
 * @property killSwitch блокировать ли сетевой трафик при обрыве туннеля.
 * @property autoConnect подключаться ли автоматически при запуске.
 */
data class AppSettings(
    val killSwitch: Boolean = DEFAULT_KILL_SWITCH,
    val autoConnect: Boolean = DEFAULT_AUTO_CONNECT,
) {
    companion object {
        /** Kill switch включён по умолчанию: обрыв туннеля не должен открывать трафик. */
        const val DEFAULT_KILL_SWITCH: Boolean = true

        /** Автоподключение выключено по умолчанию: туннель не поднимается без команды пользователя. */
        const val DEFAULT_AUTO_CONNECT: Boolean = false
    }
}

/**
 * Хранилище настроек приложения.
 *
 * Значения переживают перезапуск: настройка, сброшенная при каждом старте,
 * была бы не настройкой.
 */
interface AppSettingsStore {

    /**
     * Читает настройки.
     *
     * @return сохранённые настройки; отсутствующие значения заменяются
     *   значениями по умолчанию.
     */
    fun load(): AppSettings

    /**
     * Сохраняет настройки.
     *
     * @param settings настройки для сохранения.
     */
    fun save(settings: AppSettings)
}
