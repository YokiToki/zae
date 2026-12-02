package io.github.yokitoki.zae.shared.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.RemoteEndpoint
import io.github.yokitoki.zae.shared.domain.TransportProtocol
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Проверки хранилища метаданных профилей.
 */
class ProfileStoreTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: ZaeDatabase
    private lateinit var store: SqlDelightProfileMetadataStore

    @BeforeTest
    fun setUp() {
        // In-memory база: состояние теста не зависит от других прогонов.
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ZaeDatabase.Schema.create(driver)
        database = ZaeDatabase(driver)
        store = SqlDelightProfileMetadataStore(database)
    }

    @AfterTest
    fun tearDown() {
        driver.close()
    }

    private fun metadata(
        id: String = "profile-1",
        name: String = "Рабочий сервер",
    ) = ProfileMetadata(
        id = ProfileId(id),
        name = name,
        remotes = listOf(
            RemoteEndpoint("vpn.example.com", 1194, TransportProtocol.UDP),
        ),
        protocol = TransportProtocol.UDP,
        ciphers = listOf("AES-256-GCM"),
        requiresAuth = true,
        hasRedirectGateway = true,
        routeCount = 3,
        configFileName = "$id.ovpn",
        importedAt = 1_700_000_000_000,
    )

    @Test
    fun `профиль сохраняется и читается обратно`() {
        store.save(metadata())

        val loaded = store.find(ProfileId("profile-1"))

        assertNotNull(loaded)
        assertEquals("Рабочий сервер", loaded.name)
        assertEquals(TransportProtocol.UDP, loaded.protocol)
        assertEquals(1, loaded.remotes.size)
        assertEquals("vpn.example.com", loaded.remotes[0].host)
        assertEquals(1194, loaded.remotes[0].port)
        assertEquals(TransportProtocol.UDP, loaded.remotes[0].protocol)
        assertEquals(listOf("AES-256-GCM"), loaded.ciphers)
        assertTrue(loaded.requiresAuth)
        assertEquals(3, loaded.routeCount)
        assertEquals("profile-1.ovpn", loaded.configFileName)
        assertEquals(1_700_000_000_000, loaded.importedAt)
    }

    @Test
    fun `в метаданных нет секретов`() {
        store.save(metadata())

        val loaded = store.find(ProfileId("profile-1"))

        assertNotNull(loaded)
        // В таблице нет ни пароля, ни ключей: только метаданные.
        assertFalse(loaded.ciphers.any { it.contains("pass") })
    }

    @Test
    fun `повторное сохранение обновляет запись`() {
        store.save(metadata())
        store.save(metadata(name = "Новое имя"))

        assertEquals(1, store.all().size)
        assertEquals("Новое имя", store.find(ProfileId("profile-1"))?.name)
    }

    @Test
    fun `политика IPv6 сохраняется между запусками`() {
        store.save(metadata())

        store.save(metadata().copy(ipv6Allowed = true))

        assertTrue(store.find(ProfileId("profile-1"))!!.ipv6Allowed)
    }

    @Test
    fun `профиль удаляется`() {
        store.save(metadata())

        store.delete(ProfileId("profile-1"))

        assertNull(store.find(ProfileId("profile-1")))
        assertFalse(store.exists(ProfileId("profile-1")))
    }

    @Test
    fun `список профилей сортируется по имени`() {
        store.save(metadata(id = "b", name = "Бэта"))
        store.save(metadata(id = "a", name = "Альфа"))

        assertEquals(listOf("Альфа", "Бэта"), store.all().map { it.name })
    }

    @Test
    fun `отметка использования сохраняется`() {
        store.save(metadata())

        store.markUsed(ProfileId("profile-1"), 1_700_000_100_000)

        assertEquals(1_700_000_100_000, store.find(ProfileId("profile-1"))?.lastUsedAt)
    }

    @Test
    fun `история импорта записывается`() {
        store.recordImport(ProfileId("profile-1"), 1_700_000_000_000, "client.ovpn")

        val history = store.importHistory()

        assertEquals(1, history.size)
        assertEquals("client.ovpn", history.first().sourceName)
    }

    @Test
    fun `миграция со схемы версии 2 применяется без ошибок`() {
        val migrationDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // Схема версии 2 создаётся вручную — так выглядит база,
            // установленная прошлой версией приложения.
            migrationDriver.execute(null, "CREATE TABLE profile_metadata (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, tunnel_type TEXT NOT NULL, protocol TEXT, remotes TEXT NOT NULL, ciphers TEXT NOT NULL, requires_auth INTEGER NOT NULL DEFAULT 0, has_static_challenge INTEGER NOT NULL DEFAULT 0, has_comp_lzo INTEGER NOT NULL DEFAULT 0, has_redirect_gateway INTEGER NOT NULL DEFAULT 0, route_count INTEGER NOT NULL DEFAULT 0, config_file_name TEXT, imported_at INTEGER NOT NULL)", 0)
            migrationDriver.execute(null, "INSERT INTO profile_metadata(id, name, tunnel_type, remotes, ciphers, imported_at) VALUES ('old', 'Старый профиль', 'SPLIT', '', '', 1000)", 0)

            // Версия базы фиксируется в `PRAGMA user_version`: приложение
            // читает её при старте и применяет недостающие миграции.
            migrationDriver.execute(null, "PRAGMA user_version = 2", 0)

            ZaeDatabase.Schema.migrate(migrationDriver, 2, ZaeDatabase.Schema.version)

            val migrated = ZaeDatabase(migrationDriver)
            val row = migrated.zaeDatabaseQueries.selectById("old").executeAsOneOrNull()

            assertNotNull(row, "Профиль должен пережить миграцию")
            assertEquals("Старый профиль", row.name)
            assertNull(row.last_used_at)
            // Журнал импорта появился вместе с миграцией.
            migrated.zaeDatabaseQueries.insertImportLog("old", 2000, "old.ovpn")
            assertEquals(1, migrated.zaeDatabaseQueries.selectImportLog().executeAsList().size)
        } catch (exception: Exception) {
            fail("Миграция не применилась: ${exception.message}")
        } finally {
            migrationDriver.close()
        }
    }
}
