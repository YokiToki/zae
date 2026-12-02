package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.ovpn.ImportResult
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import io.github.yokitoki.zae.shared.ovpn.ProfileMetadataStore
import io.github.yokitoki.zae.shared.ovpn.ProfileStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Проверки приёма профиля: от конвейера импорта до отказа по отзыву.
 */
class ProfileReceiverTest {

    @Test
    fun `профиль принимается и попадает в список`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        val content = "client\nremote vpn.example.com 1194\nproto udp\n"
        receiver.begin("device-1")
        val messages = ProfileSender.prepare(
            content = content.toByteArray(),
            sha256 = Sha256.hash(content.toByteArray()),
            name = "work.ovpn",
        )
        for (message in messages.dropLast(1)) {
            receiver.accept(message)
        }
        val result = receiver.finish()

        assertTrue(result is ImportResult.Success)
        val metadata = metadataStore.all().single()
        assertEquals("work", metadata.name)
        assertTrue(storage.list().isNotEmpty())
    }

    @Test
    fun `отозванное устройство не может начать приём`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-1", "ZAE TV", 100L))
        devices.revoke("device-1", 200L)

        val receiver = ProfileReceiver(
            importer = ProfileImporter(MemoryProfileStorage(), MemoryMetadataStore()),
            revocationChecker = DeviceRevocationChecker(devices),
        )

        val error = assertFailsWith<PairingError.DeviceRevoked> { receiver.begin("device-1") }
        assertTrue(error.message!!.contains("отозвано"))
    }

    @Test
    fun `файл с неверной суммой не импортируется`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        receiver.begin("device-1")
        receiver.accept(
            ProfileTransferFormat.encodeHeader(
                ProfileTransferFormat.Header(
                    totalBytes = 6,
                    sha256 = ByteArray(32),
                    name = "bad.ovpn",
                ),
            ),
        )
        receiver.accept(ProfileTransferFormat.encodeChunk("client".toByteArray()))

        assertFailsWith<PairingError.IntegrityMismatch> { receiver.finish() }
        assertTrue(metadataStore.all().isEmpty())
        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `отклонённый конвейером профиль не остаётся в базе`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        // Директива `script-security` отсутствует в allowlist: профиль
        // должен быть отклонён конвейером импорта.
        val content = "client\nremote vpn.example.com 1194\nscript-security 2\n"
        receiver.begin("device-1")
        val messages = ProfileSender.prepare(
            content = content.toByteArray(),
            sha256 = Sha256.hash(content.toByteArray()),
            name = "bad.ovpn",
        )
        for (message in messages.dropLast(1)) {
            receiver.accept(message)
        }

        assertFailsWith<PairingError.ProfileRejected> { receiver.finish() }
        assertTrue(metadataStore.all().isEmpty())
    }

    @Test
    fun `прерванный приём очищает состояние`() {
        val receiver = ProfileReceiver(
            importer = ProfileImporter(MemoryProfileStorage(), MemoryMetadataStore()),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        receiver.begin("device-1")
        receiver.accept(ProfileTransferFormat.encodeChunk("client".toByteArray()))
        receiver.abort()

        assertEquals(null, receiver.currentDeviceId)
        assertFailsWith<PairingError.ChannelIntegrity> { receiver.finish() }
    }
}

/**
 * Хранилище профилей в памяти.
 */
internal class MemoryProfileStorage : ProfileStorage {

    private val files = linkedMapOf<String, String>()

    override fun ensureReady() = Unit

    override fun list(): List<String> = files.keys.toList()

    override fun exists(name: String): Boolean = files.containsKey(name)

    override fun read(name: String): String = files[name].orEmpty()

    override fun write(name: String, content: String) {
        files[name] = content
    }

    override fun delete(name: String) {
        files.remove(name)
    }

    override fun filePermissions(name: String): String = "0600"

    override fun directoryPermissions(): String = "0700"
}

/**
 * Хранилище метаданных в памяти.
 */
internal class MemoryMetadataStore : ProfileMetadataStore {

    private val profiles = linkedMapOf<String, io.github.yokitoki.zae.shared.domain.ProfileMetadata>()

    override fun save(metadata: io.github.yokitoki.zae.shared.domain.ProfileMetadata) {
        profiles[metadata.id.value] = metadata
    }

    override fun find(profileId: io.github.yokitoki.zae.shared.domain.ProfileId) =
        profiles[profileId.value]

    override fun all(): List<io.github.yokitoki.zae.shared.domain.ProfileMetadata> =
        profiles.values.toList()

    override fun exists(profileId: io.github.yokitoki.zae.shared.domain.ProfileId): Boolean =
        profiles.containsKey(profileId.value)

    override fun delete(profileId: io.github.yokitoki.zae.shared.domain.ProfileId) {
        profiles.remove(profileId.value)
    }
}
