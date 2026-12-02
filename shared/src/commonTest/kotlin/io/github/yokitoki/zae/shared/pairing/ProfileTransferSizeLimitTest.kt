package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Проверки ограничения размера передаваемого профиля.
 */
class ProfileTransferSizeLimitTest {

    @Test
    fun `файл больше допустимого размера отклоняется`() {
        val content = ByteArray(ProfileTransferFormat.MAX_PROFILE_BYTES + 1)

        val error = assertFailsWith<PairingError.PayloadTooLarge> {
            ProfileSender.prepare(content, Sha256.hash(content), "huge.ovpn")
        }

        assertTrue(error.message!!.contains("больше допустимого размера"))
    }

    @Test
    fun `файл ровно на границе допускается`() {
        val content = ByteArray(ProfileTransferFormat.MAX_PROFILE_BYTES)

        val messages = ProfileSender.prepare(content, Sha256.hash(content), "limit.ovpn")

        assertTrue(messages.isNotEmpty())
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
    fun `файл больше лимита отклоняется при приёме`() {
        val assembler = ProfileTransferAssembler(maxBytes = 16)

        val error = assertFailsWith<PairingError.PayloadTooLarge> {
            assembler.acceptHeader(
                ProfileTransferFormat.encodeHeader(
                    ProfileTransferFormat.Header(
                        totalBytes = 1024,
                        sha256 = ByteArray(32),
                        name = "x.ovpn",
                    ),
                ),
            )
        }

        assertTrue(error.message!!.contains("больше допустимого размера"))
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
