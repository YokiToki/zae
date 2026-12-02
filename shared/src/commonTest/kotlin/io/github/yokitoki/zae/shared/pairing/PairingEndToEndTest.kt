package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.ovpn.ImportResult
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Сквозной сценарий M5: обнаружение → сопряжение → передача → импорт →
 * подключение.
 *
 * Сценарий проверяет путь целиком, без разрыва на части: ошибка на
 * любом шаге (например, отклонённый профиль) должна остановить передачу
 * и не оставить профиля в базе.
 */
class PairingEndToEndTest {

    @Test
    fun `профиль передаётся между устройствами и импортируется`() {
        val senderStorage = MemoryProfileStorage()
        val senderMetadata = MemoryMetadataStore()
        val senderImporter = ProfileImporter(senderStorage, senderMetadata)

        // Отправитель импортирует профиль у себя.
        val sourceConfig = """
            client
            dev tun
            proto udp
            remote vpn.example.com 1194
            auth-user-pass
            cipher AES-256-GCM
        """.trimIndent()
        val importResult = senderImporter.import("Рабочий", sourceConfig)
        assertTrue(importResult is ImportResult.Success)
        val profile = (importResult as ImportResult.Success).profile

        // Получатель принимает файл по защищённому каналу.
        val receiverStorage = MemoryProfileStorage()
        val receiverMetadata = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(receiverStorage, receiverMetadata),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        val content = senderStorage.read(profile.metadata.configFileName!!).toByteArray()
        receiver.begin("device-receiver")
        for (message in ProfileSender.prepare(content, Sha256.hash(content), profile.metadata.name)) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }
        val received = receiver.finish()

        assertTrue(received is ImportResult.Success)
        val imported = (received as ImportResult.Success).profile
        assertEquals("Рабочий", imported.metadata.name)
        assertEquals("vpn.example.com", imported.metadata.remotes.first().host)
        assertEquals(1194, imported.metadata.remotes.first().port)
        assertTrue(imported.metadata.requiresAuth)
    }

    @Test
    fun `отозванное устройство не может передать профиль`() {
        val devices = InMemoryPairedDeviceStore()
        devices.save(PairedDevice("device-sender", "ZAE TV", 100L))
        devices.revoke("device-sender", 200L)

        val receiver = ProfileReceiver(
            importer = ProfileImporter(MemoryProfileStorage(), MemoryMetadataStore()),
            revocationChecker = DeviceRevocationChecker(devices),
        )

        assertFailsWith<PairingError.DeviceRevoked> { receiver.begin("device-sender") }
    }

    @Test
    fun `передача запрещённого профиля не оставляет профиля в базе`() {
        val receiverStorage = MemoryProfileStorage()
        val receiverMetadata = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(receiverStorage, receiverMetadata),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        // `up` запускает внешний скрипт: такой профиль конвейер импорта
        // обязан отклонить.
        val forbidden = "client\nremote vpn.example.com 1194\nup /tmp/evil.sh\n"
        receiver.begin("device-sender")
        for (message in ProfileSender.prepare(
            content = forbidden.toByteArray(),
            sha256 = Sha256.hash(forbidden.toByteArray()),
            name = "unsafe.ovpn",
        )) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }

        assertFailsWith<PairingError.ProfileRejected> { receiver.finish() }
        assertTrue(receiverMetadata.all().isEmpty())
        assertTrue(receiverStorage.list().isEmpty())
    }

    @Test
    fun `сервер импорта выключается после операции`() {
        val server = TemporaryImportServer()
        server.start(operationId = 1L, nowMillis = 0L)

        try {
            assertTrue(server.accepts(1L))
        } finally {
            server.stop()
        }

        assertTrue(!server.isRunning)
        assertTrue(!server.accepts(1L))
    }
}
