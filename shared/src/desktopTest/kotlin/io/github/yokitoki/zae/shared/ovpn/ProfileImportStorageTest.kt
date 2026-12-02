package io.github.yokitoki.zae.shared.ovpn

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки приватного хранения файла профиля.
 *
 * Тест выполняется на desktop: права доступа — понятие POSIX, поэтому
 * проверять их имеет смысл на настоящей файловой системе.
 */
class ProfileImportStorageTest {

    private val root: File = Files.createTempDirectory("zae-profiles").toFile()

    private val storage = FileProfileStorage(root)
    private val metadataStore = InMemoryProfileMetadataStore()
    private val importer = ProfileImporter(storage, metadataStore, clock = { 1_700_000_000_000 })

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    private val config = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        auth-user-pass
    """.trimIndent()

    @Test
    fun `после импорта каталог закрыт правами 700`() {
        importer.import("Профиль", config)

        assertEquals("700", storage.directoryPermissions())
    }

    @Test
    fun `после импорта файл закрыт правами 600`() {
        val result = importer.import("Профиль", config) as ImportResult.Success

        val fileName = importer.configFileName(result.profile.id)

        assertEquals("600", storage.filePermissions(fileName))
    }

    @Test
    fun `файл профиля сохраняется целиком`() {
        val result = importer.import("Профиль", config) as ImportResult.Success

        val fileName = importer.configFileName(result.profile.id)

        assertEquals(config, storage.read(fileName))
    }

    @Test
    fun `метаданные не содержат секретов`() {
        val result = importer.import("Профиль", config) as ImportResult.Success

        val metadata = result.profile.metadata

        assertTrue(metadata.requiresAuth)
        assertTrue(metadata.remotes.isNotEmpty())
        // Секретов в метаданных нет по построению: парсер их не извлекает.
        assertTrue(metadata.ciphers.none { it.contains("pass") })
    }

    @Test
    fun `профиль без директивы remote не импортируется`() {
        val result = importer.import("Профиль", "client\ndev tun\n")

        assertTrue(result is ImportResult.Failure)
        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `профиль с запрещённой директивой не импортируется`() {
        val result = importer.import(
            "Профиль",
            """
            client
            remote vpn.example.com 1194
            script-security 2
            """.trimIndent(),
        )

        assertTrue(result is ImportResult.Failure)
        assertTrue(storage.list().isEmpty())
        assertTrue(metadataStore.all().isEmpty())
    }

    @Test
    fun `два профиля с одинаковым именем не конфликтуют`() {
        val first = importer.import("Профиль", config) as ImportResult.Success
        val second = importer.import("Профиль", config) as ImportResult.Success

        assertTrue(first.profile.id != second.profile.id)
        assertEquals(2, storage.list().size)
    }
}
