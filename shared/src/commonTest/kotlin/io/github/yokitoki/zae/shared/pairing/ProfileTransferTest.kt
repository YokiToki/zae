package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.ovpn.ProfileStorage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Проверки передачи профиля: формат, целостность и лимиты.
 */
class ProfileTransferTest {

    @Test
    fun `файл передаётся частями и собирается обратно`() {
        val content = "client\nremote vpn.example.com 1194\n".toByteArray()
        val digest = Sha256.hash(content)

        val messages = ProfileSender.prepare(content, digest, "work.ovpn")

        // Заголовок, части и признак конца.
        assertTrue(messages.size >= 2)
        assertTrue(ProfileTransferFormat.isEnd(messages.last()))

        val assembler = ProfileTransferAssembler()
        for (message in messages.dropLast(1)) {
            assembler.accept(message)
        }
        val received = assembler.finish()

        assertEquals("work.ovpn", received.name)
        assertTrue(received.content.contentEquals(content))
        assertTrue(received.sha256.contentEquals(digest))
    }

    @Test
    fun `файл с неверной контрольной суммой отбрасывается`() {
        val content = "client\n".toByteArray()
        val wrongDigest = ByteArray(32) { it.toByte() }

        val messages = ProfileSender.prepare(content, wrongDigest, "bad.ovpn")

        val assembler = ProfileTransferAssembler()
        for (message in messages.dropLast(1)) {
            assembler.accept(message)
        }

        assertFailsWith<PairingError.IntegrityMismatch> { assembler.finish() }
    }

    @Test
    fun `файл больше допустимого размера отклоняется`() {
        val content = ByteArray(ProfileTransferFormat.MAX_PROFILE_BYTES + 1)

        val error = assertFailsWith<PairingError.PayloadTooLarge> {
            ProfileSender.prepare(content, ByteArray(32), "huge.ovpn")
        }

        assertTrue(error.message!!.contains("больше допустимого размера"))
    }

    @Test
    fun `превышение лимита при сборке отбрасывается`() {
        val assembler = ProfileTransferAssembler(maxBytes = 16)
        assembler.acceptHeader(
            ProfileTransferFormat.encodeHeader(
                ProfileTransferFormat.Header(
                    totalBytes = 8,
                    sha256 = ByteArray(32),
                    name = "x.ovpn",
                ),
            ),
        )

        // Заголовок объявил 8 байт, а пришло 32: объём превышен.
        assertFailsWith<PairingError.PayloadTooLarge> {
            assembler.acceptChunk(ProfileTransferFormat.encodeChunk(ByteArray(32)))
        }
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
    fun `файл делится на части ограниченного размера`() {
        val content = ByteArray(ProfileTransferFormat.CHUNK_BYTES * 2 + 17) { (it % 251).toByte() }

        val chunks = ProfileTransferFormat.split(content)

        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.size <= ProfileTransferFormat.CHUNK_BYTES })
        assertEquals(content.size, chunks.sumOf { it.size })
    }

    @Test
    fun `пустой файл делится на ноль частей`() {
        assertTrue(ProfileTransferFormat.split(ByteArray(0)).isEmpty())
    }
}
