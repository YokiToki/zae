package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.ovpn.FileProfileStorage
import io.github.yokitoki.zae.shared.ovpn.InMemoryProfileMetadataStore
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import io.github.yokitoki.zae.shared.ui.state.ProfilesStateHolder
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверка полного пути импорта с диска.
 *
 * Путь состоит из двух частей: настольный слой читает файл и объясняет
 * причину отказа, а общий конвейер решает, допустима ли конфигурация.
 * Проверка проходит по обоим шагам сразу, чтобы убедиться, что они
 * состыкованы: профиль, принятый конвейером, появляется в списке и
 * выделяется, а отклонённый конвейером — не появляется.
 */
class DesktopImportPipelineTest {

    private val root: File = Files.createTempDirectory("zae-desktop-import").toFile()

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
    """.trimIndent()

    @Test
    fun `прочитанный файл импортируется и выделяется`() = runTest {
        val file = File(root, "work-server.ovpn")
        file.writeText(config)
        val holder = ProfilesStateHolder(importer, metadataStore, this)

        val prepared = DesktopProfileImporter.prepare(file)
        assertNotNull(prepared)
        val ready = prepared as DesktopImportResult.Ready
        holder.importProfile(ready.suggestedName, ready.content)
        advanceUntilIdle()
        holder.refresh()
        advanceUntilIdle()

        val state = holder.state.value
        assertEquals(1, state.profiles.size)
        assertEquals(state.profiles.first().id, state.selectedProfileId)
        assertNull(state.errorMessage)
    }

    @Test
    fun `файл с запрещённой директивой отклоняется конвейером`() = runTest {
        val file = File(root, "bad.ovpn")
        file.writeText(
            """
            client
            remote vpn.example.com 1194
            script-security 2
            """.trimIndent(),
        )
        val holder = ProfilesStateHolder(importer, metadataStore, this)

        val prepared = DesktopProfileImporter.prepare(file)
        assertNotNull(prepared)
        val ready = prepared as DesktopImportResult.Ready
        holder.importProfile(ready.suggestedName, ready.content)
        advanceUntilIdle()
        holder.refresh()
        advanceUntilIdle()

        val state = holder.state.value
        assertTrue(state.profiles.isEmpty())
        assertNotNull(state.errorMessage)
    }

    @Test
    fun `файл без директивы remote отклоняется конвейером`() = runTest {
        val file = File(root, "empty.ovpn")
        file.writeText("client\ndev tun\n")
        val holder = ProfilesStateHolder(importer, metadataStore, this)

        val prepared = DesktopProfileImporter.prepare(file)
        assertNotNull(prepared)
        val ready = prepared as DesktopImportResult.Ready
        holder.importProfile(ready.suggestedName, ready.content)
        advanceUntilIdle()
        holder.refresh()
        advanceUntilIdle()

        assertTrue(holder.state.value.profiles.isEmpty())
        assertNotNull(holder.state.value.errorMessage)
    }
}
