package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Проверки отказа импорта профиля, не прошедшего allowlist.
 *
 * Отклонённый профиль не должен оставлять следов: временный файл
 * удаляется, профиль не появляется в списке, а ошибка объясняет причину,
 * не раскрывая содержимого файла.
 */
class RejectedTransferTest {

    @Test
    fun `профиль с запрещённой директивой отклоняется`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        val content = "client\nremote vpn.example.com 1194\nup /tmp/evil.sh\n"
        receiver.begin("device-sender")
        for (message in ProfileSender.prepare(
            content = content.toByteArray(),
            sha256 = Sha256.hash(content.toByteArray()),
            name = "unsafe.ovpn",
        )) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }

        val error = assertFailsWith<PairingError.ProfileRejected> { receiver.finish() }

        assertTrue(error.message!!.isNotEmpty())
        assertTrue(metadataStore.all().isEmpty())
        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `профиль с внешним сертификатом отклоняется`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        // Сертификат должен быть встроен в конфигурацию: ссылка на
        // внешний файл означает, что содержимое вне контроля приложения.
        val content = "client\nremote vpn.example.com 1194\nca /etc/ssl/certs/ca.crt\n"
        receiver.begin("device-sender")
        for (message in ProfileSender.prepare(
            content = content.toByteArray(),
            sha256 = Sha256.hash(content.toByteArray()),
            name = "external-ca.ovpn",
        )) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }

        assertFailsWith<PairingError.ProfileRejected> { receiver.finish() }
        assertTrue(metadataStore.all().isEmpty())
    }

    @Test
    fun `после отказа состояние приёма сброшено`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        val content = "client\nremote vpn.example.com 1194\nup /tmp/evil.sh\n"
        receiver.begin("device-sender")
        for (message in ProfileSender.prepare(
            content = content.toByteArray(),
            sha256 = Sha256.hash(content.toByteArray()),
            name = "unsafe.ovpn",
        )) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }

        assertFailsWith<PairingError.ProfileRejected> { receiver.finish() }
        receiver.abort()

        assertTrue(receiver.currentDeviceId == null)
        assertTrue(storage.list().isEmpty())
    }
}
