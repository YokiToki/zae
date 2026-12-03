package io.github.yokitoki.zae.shared.db

import io.github.yokitoki.zae.shared.settings.AppSettings
import io.github.yokitoki.zae.shared.settings.AppSettingsStore

/**
 * Хранилище настроек приложения поверх SQLDelight.
 *
 * Секретов в таблице нет: хранятся только флаги поведения.
 */
class SqlDelightAppSettingsStore(
    private val database: ZaeDatabase,
) : AppSettingsStore {

    private val queries get() = database.zaeDatabaseQueries

    override fun load(): AppSettings = AppSettings(
        killSwitch = readBoolean(KEY_KILL_SWITCH, AppSettings.DEFAULT_KILL_SWITCH),
        autoConnect = readBoolean(KEY_AUTO_CONNECT, AppSettings.DEFAULT_AUTO_CONNECT),
    )

    override fun save(settings: AppSettings) {
        queries.transaction {
            queries.upsertSetting(KEY_KILL_SWITCH, settings.killSwitch.toString())
            queries.upsertSetting(KEY_AUTO_CONNECT, settings.autoConnect.toString())
        }
    }

    /**
     * Читает булево значение по ключу.
     *
     * @param key ключ настройки.
     * @param default значение по умолчанию.
     */
    private fun readBoolean(key: String, default: Boolean): Boolean {
        val stored = queries.selectSetting(key).executeAsOneOrNull() ?: return default
        return stored.toBooleanStrictOrNull() ?: default
    }

    private companion object {
        const val KEY_KILL_SWITCH = "kill_switch"
        const val KEY_AUTO_CONNECT = "auto_connect"
    }
}
