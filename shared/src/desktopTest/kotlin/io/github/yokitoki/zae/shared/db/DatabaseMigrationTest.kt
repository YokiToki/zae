package io.github.yokitoki.zae.shared.db

import java.io.File
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки открытия базы метаданных и её миграции.
 *
 * Проверяются три случая: свежая база, база без отметки версии
 * (`PRAGMA user_version`) и база предыдущей версии схемы.
 */
class DatabaseMigrationTest {

    private lateinit var file: File

    @BeforeTest
    fun setUp() {
        file = File.createTempFile("zae-migration", ".db")
        file.delete()
    }

    @AfterTest
    fun tearDown() {
        file.delete()
    }

    @Test
    fun `свежая база получает текущую схему`() {
        openZaeDatabase(file.path)

        assertTrue(hasTable("profile_metadata"))
        assertTrue(hasColumn("profile_metadata", "ipv6_allowed"))
        assertTrue(hasTable("paired_devices"))
        assertTrue(hasTable("app_settings"))
        assertEquals(ZaeDatabase.Schema.version, readUserVersion())
    }

    @Test
    fun `база без отметки версии обновляется без повторного создания`() {
        // База, созданная прошлой версией приложения: таблицы есть, а
        // `PRAGMA user_version` не выставлен. Создавать схему заново
        // нельзя — таблицы уже существуют.
        createOldSchema()
        assertEquals(0L, readUserVersion())

        openZaeDatabase(file.path)

        assertTrue(hasColumn("profile_metadata", "ipv6_allowed"))
        assertEquals(ZaeDatabase.Schema.version, readUserVersion())
    }

    @Test
    fun `база предыдущей версии схемы мигрируется`() {
        // Версия 3: колонки настройки IPv6 ещё нет, а отметка версии
        // выставлена.
        createOldSchema(version = 3L, withIpv6Column = false)

        openZaeDatabase(file.path)

        assertTrue(hasColumn("profile_metadata", "ipv6_allowed"))
        assertEquals(ZaeDatabase.Schema.version, readUserVersion())
    }

    @Test
    fun `база версии 4 мигрируется добавлением таблицы устройств`() {
        // Версия 4: колонка настройки IPv6 уже есть, а таблицы
        // сопряжённых устройств ещё нет.
        createOldSchema(version = 4L, withIpv6Column = true, withPairedDevices = false)

        openZaeDatabase(file.path)

        assertTrue(hasTable("paired_devices"))
        assertTrue(hasColumn("paired_devices", "revoked_at"))
        assertEquals(ZaeDatabase.Schema.version, readUserVersion())
    }

    @Test
    fun `после миграции список устройств работает`() {
        createOldSchema(version = 4L, withIpv6Column = true, withPairedDevices = false)

        val database = openZaeDatabase(file.path)
        val store = SqlDelightPairedDeviceStore(database)
        store.save(
            io.github.yokitoki.zae.shared.pairing.PairedDevice(
                deviceId = "device-1",
                displayName = "ZAE TV",
                pairedAt = 100L,
            ),
        )

        assertEquals(1, store.all().size)
        assertEquals("ZAE TV", store.find("device-1")?.displayName)
    }

    @Test
    fun `база версии 5 мигрируется добавлением таблицы настроек`() {
        // Версия 5: таблица настроек ещё не существует.
        createOldSchema(version = 5L, withIpv6Column = true, withPairedDevices = true)

        openZaeDatabase(file.path)

        assertTrue(hasTable("app_settings"))
        assertEquals(ZaeDatabase.Schema.version, readUserVersion())
    }

    @Test
    fun `после миграции настройки сохраняются`() {
        createOldSchema(version = 5L, withIpv6Column = true, withPairedDevices = true)

        val database = openZaeDatabase(file.path)
        val store = SqlDelightAppSettingsStore(database)

        store.save(
            io.github.yokitoki.zae.shared.settings.AppSettings(
                killSwitch = false,
                autoConnect = true,
            ),
        )

        val loaded = store.load()
        assertEquals(false, loaded.killSwitch)
        assertEquals(true, loaded.autoConnect)
    }

    /**
     * Создаёт базу в состоянии прошлой версии.
     */
    private fun createOldSchema(
        version: Long = 0L,
        withIpv6Column: Boolean = true,
        withPairedDevices: Boolean = false,
    ) {
        DriverManager.getConnection("jdbc:sqlite:${file.path}").use { connection ->
            connection.createStatement().use { statement ->
                statement.execute(
                    """
                    CREATE TABLE profile_metadata (
                        id TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        remotes TEXT NOT NULL,
                        protocol TEXT,
                        ciphers TEXT NOT NULL,
                        requires_auth INTEGER NOT NULL,
                        has_static_challenge INTEGER NOT NULL,
                        has_redirect_gateway INTEGER NOT NULL,
                        has_comp_lzo INTEGER NOT NULL,
                        route_count INTEGER NOT NULL,
                        config_file_name TEXT,
                        imported_at INTEGER NOT NULL,
                        last_used_at INTEGER
                    )
                    """.trimIndent(),
                )
                if (withIpv6Column) {
                    statement.execute(
                        "ALTER TABLE profile_metadata ADD COLUMN ipv6_allowed INTEGER NOT NULL DEFAULT 0",
                    )
                }
                if (withPairedDevices) {
                    statement.execute(
                        """
                        CREATE TABLE paired_devices (
                            device_id TEXT NOT NULL PRIMARY KEY,
                            display_name TEXT NOT NULL,
                            paired_at INTEGER NOT NULL,
                            revoked_at INTEGER
                        )
                        """.trimIndent(),
                    )
                }
                statement.execute("PRAGMA user_version = $version")
            }
        }
    }

    private fun hasTable(name: String): Boolean = DriverManager
        .getConnection("jdbc:sqlite:${file.path}")
        .use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = '$name'",
                ).use { result ->
                    result.next() && result.getLong(1) > 0
                }
            }
        }

    private fun hasColumn(table: String, column: String): Boolean = DriverManager
        .getConnection("jdbc:sqlite:${file.path}")
        .use { connection ->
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
        }

    private fun readUserVersion(): Long = DriverManager
        .getConnection("jdbc:sqlite:${file.path}")
        .use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("PRAGMA user_version").use { result ->
                    if (result.next()) result.getLong(1) else -1L
                }
            }
        }
}
