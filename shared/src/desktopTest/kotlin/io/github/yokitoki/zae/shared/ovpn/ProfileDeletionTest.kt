package io.github.yokitoki.zae.shared.ovpn

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки удаления и переименования профиля.
 */
class ProfileDeletionTest {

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
        proto udp
        remote vpn.example.com 1194
    """.trimIndent()

    @Test
    fun `после удаления файла на диске не остаётся`() {
        val imported = importer.import("Профиль", config) as ImportResult.Success
        val fileName = importer.configFileName(imported.profile.id)

        assertTrue(storage.exists(fileName))

        importer.delete(imported.profile.id)

        assertFalse(storage.exists(fileName))
        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `после удаления метаданные пропадают`() {
        val imported = importer.import("Профиль", config) as ImportResult.Success

        importer.delete(imported.profile.id)

        assertTrue(metadataStore.all().isEmpty())
        assertFalse(metadataStore.exists(imported.profile.id))
    }

    @Test
    fun `удаление несуществующего профиля сообщает об ошибке`() {
        val result = importer.delete(io.github.yokitoki.zae.shared.domain.ProfileId("нет-такого"))

        assertTrue(result is ImportResult.Failure)
    }

    @Test
    fun `переименование меняет имя и сохраняет файл`() {
        val imported = importer.import("Старое имя", config) as ImportResult.Success
        val fileName = importer.configFileName(imported.profile.id)

        val renamed = importer.rename(imported.profile.id, "Новое имя") as ImportResult.Success

        assertEquals("Новое имя", renamed.profile.name)
        assertTrue(storage.exists(fileName))
        assertEquals(config, storage.read(fileName))
    }

    @Test
    fun `переименование в пустое имя отклоняется`() {
        val imported = importer.import("Профиль", config) as ImportResult.Success

        val result = importer.rename(imported.profile.id, "   ")

        assertTrue(result is ImportResult.Failure)
    }

    @Test
    fun `после удаления профиля импорт с тем же именем снова создаёт файл`() {
        val imported = importer.import("Профиль", config) as ImportResult.Success
        importer.delete(imported.profile.id)

        val again = importer.import("Профиль", config) as ImportResult.Success

        assertEquals(imported.profile.id, again.profile.id)
        assertTrue(storage.exists(importer.configFileName(again.profile.id)))
    }
}
