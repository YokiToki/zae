package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Проверки целостности передаваемого профиля.
 *
 * Файл с неверной контрольной суммой отбрасывается **до** импорта: он
 * не должен попасть в конвейер импорта даже на мгновение.
 */
class ProfileIntegrityTest {

    @Test
    fun `файл с неверной контрольной суммой отклоняется`() {
        val content = "client\nremote vpn.example.com 1194\n".toByteArray()
        val wrongDigest = ByteArray(32) { it.toByte() }

        val messages = ProfileSender.prepare(content, wrongDigest, "bad.ovpn")

        val assembler = ProfileTransferAssembler()
        for (message in messages.dropLast(1)) {
            assembler.accept(message)
        }

        assertFailsWith<PairingError.IntegrityMismatch> { assembler.finish() }
    }

    @Test
    fun `подмена содержимого обнаруживается`() {
        val content = "client\nremote vpn.example.com 1194\n".toByteArray()
        val messages = ProfileSender.prepare(content, Sha256.hash(content), "work.ovpn")

        // Содержимое подменено после того, как контрольная сумма была
        // посчитана. Длина сохраняется: иначе сработала бы проверка
        // размера, а не проверка целостности.
        val tampered = messages.toMutableList()
        val original = ProfileTransferFormat.decodeChunk(tampered[1])!!
        val forged = "client\nremote vpn.exampl3.com 1194\n".toByteArray()
        check(forged.size == original.size)
        tampered[1] = ProfileTransferFormat.encodeChunk(forged)

        val assembler = ProfileTransferAssembler()
        for (message in tampered.dropLast(1)) {
            assembler.accept(message)
        }

        assertFailsWith<PairingError.IntegrityMismatch> { assembler.finish() }
    }

    @Test
    fun `файл с верной контрольной суммой принимается`() {
        val content = "client\nremote vpn.example.com 1194\n".toByteArray()
        val messages = ProfileSender.prepare(content, Sha256.hash(content), "work.ovpn")

        val assembler = ProfileTransferAssembler()
        for (message in messages.dropLast(1)) {
            assembler.accept(message)
        }
        val received = assembler.finish()

        assertContentEquals(content, received.content)
        assertTrue(received.sha256.contentEquals(Sha256.hash(content)))
    }

    @Test
    fun `обрыв передачи обнаруживается по размеру`() {
        val content = "client\nremote vpn.example.com 1194\n".toByteArray()
        val messages = ProfileSender.prepare(content, Sha256.hash(content), "work.ovpn")

        val assembler = ProfileTransferAssembler()
        // Заголовок принят, но часть файла потеряна.
        assembler.accept(messages.first())
        assembler.accept(ProfileTransferFormat.encodeChunk(ByteArray(4)))

        assertFailsWith<PairingError.ChannelIntegrity> { assembler.finish() }
    }

    @Test
    fun `файл завершён без заголовка отклоняется`() {
        val assembler = ProfileTransferAssembler()

        assertFailsWith<PairingError.ChannelIntegrity> { assembler.finish() }
    }

    @Test
    fun `неизвестный тип сообщения отклоняется`() {
        val assembler = ProfileTransferAssembler()

        assertFailsWith<PairingError.ChannelIntegrity> { assembler.accept(byteArrayOf(0x7F)) }
    }
}
