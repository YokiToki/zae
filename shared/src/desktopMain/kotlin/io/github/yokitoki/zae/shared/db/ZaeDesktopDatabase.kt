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
        version == 0L && !hasSchema(path) -> {
            ZaeDatabase.Schema.create(driver)
            writeUserVersion(path, ZaeDatabase.Schema.version)
        }

        version == 0L -> {
            // База создана прошлой версией приложения, которая не
            // выставляла `user_version`. Фактическая версия определяется
            // по составу таблиц, иначе миграция была бы применена
            // повторно к уже существующей схеме.
            val actual = detectSchemaVersion(path)
            if (actual < ZaeDatabase.Schema.version) {
                ZaeDatabase.Schema.migrate(driver, actual, ZaeDatabase.Schema.version)
            }
            writeUserVersion(path, ZaeDatabase.Schema.version)
        }

        version < ZaeDatabase.Schema.version -> {
            ZaeDatabase.Schema.migrate(driver, version, ZaeDatabase.Schema.version)
            writeUserVersion(path, ZaeDatabase.Schema.version)
        }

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

/**
 * Записывает версию схемы в базу.
 *
 * @param path путь к файлу базы.
 * @param version версия схемы.
 */
private fun writeUserVersion(path: String, version: Long) {
    try {
        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA user_version = $version")
            }
        }
    } catch (error: java.sql.SQLException) {
        // Версия схемы — вспомогательная величина: её неудачная запись
        // не должна мешать работе приложения. Фактическое состояние
        // схемы всё равно определяется по таблице `sqlite_master`.
    }
}

/**
 * Проверяет, есть ли в базе таблицы приложения.
 *
 * @param path путь к файлу базы.
 * @return `true`, если схема уже создана.
 */
private fun hasSchema(path: String): Boolean = detectSchemaVersion(path) > 0L

/**
 * Определяет версию схемы по составу таблиц и колонок.
 *
 * Используется для баз, созданных версией приложения, которая ещё не
 * выставляла `PRAGMA user_version`. Версия определяется по наличию
 * колонок и таблиц: по одной таблице нельзя отличить схему версии 3
 * от версии 4, а миграция поверх уже применённой упала бы.
 *
 * @param path путь к файлу базы.
 * @return версия схемы: `0`, если схемы нет.
 */
private fun detectSchemaVersion(path: String): Long = try {
    DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
        if (!hasTable(connection, "profile_metadata")) {
            return@use 0L
        }
        when {
            !hasColumn(connection, "profile_metadata", "ipv6_allowed") -> 3L
            !hasTable(connection, "paired_devices") -> 4L
            else -> ZaeDatabase.Schema.version
        }
    }
} catch (error: java.sql.SQLException) {
    0L
}

/**
 * Проверяет, есть ли в базе таблица.
 *
 * @param connection открытое соединение с базой.
 * @param table имя таблицы.
 * @return `true`, если таблица существует.
 */
private fun hasTable(connection: java.sql.Connection, table: String): Boolean = try {
    connection.prepareStatement(
        "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?",
    ).use { statement ->
        statement.setString(1, table)
        statement.executeQuery().use { result ->
            result.next() && result.getLong(1) > 0
        }
    }
} catch (error: java.sql.SQLException) {
    false
}

/**
 * Проверяет, есть ли в таблице колонка.
 *
 * @param connection открытое соединение с базой.
 * @param table имя таблицы.
 * @param column имя колонки.
 * @return `true`, если колонка существует.
 */
private fun hasColumn(connection: java.sql.Connection, table: String, column: String): Boolean = try {
    connection.createStatement().use { statement ->
        statement.executeQuery("PRAGMA table_info($table)").use { result ->
            var found = false
            while (result.next()) {
                if (result.getString(2) == column) {
                    found = true
                    break
                }
            }
            found
        }
    }
} catch (error: java.sql.SQLException) {
    false
}
