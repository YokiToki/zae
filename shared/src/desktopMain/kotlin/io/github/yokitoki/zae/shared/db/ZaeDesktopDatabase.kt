package io.github.yokitoki.zae.shared.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import java.sql.DriverManager

/**
 * Открывает базу метаданных профилей на настольной платформе.
 *
 * Схема создаётся при первом запуске и обновляется миграциями при
 * обновлении приложения: версия хранится в `PRAGMA user_version`.
 *
 * @param path путь к файлу базы.
 * @return готовая к работе база.
 */
fun openZaeDatabase(path: String): ZaeDatabase {
    val driver = JdbcSqliteDriver("jdbc:sqlite:$path")

    val version = readUserVersion(path)
    when {
        version == 0L -> ZaeDatabase.Schema.create(driver)
        version < ZaeDatabase.Schema.version ->
            ZaeDatabase.Schema.migrate(driver, version, ZaeDatabase.Schema.version)

        else -> Unit
    }

    return ZaeDatabase(driver)
}

/**
 * Читает версию схемы базы.
 *
 * @param path путь к файлу базы.
 * @return версия схемы либо `0`, если базы ещё нет.
 */
private fun readUserVersion(path: String): Long = try {
    DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
        connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA user_version").use { result ->
                if (result.next()) {
                    result.getLong(1)
                } else {
                    0L
                }
            }
        }
    }
} catch (error: java.sql.SQLException) {
    0L
}
