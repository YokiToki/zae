package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Проверки защищённого канала: шифрование, аутентификация, защита от
 * повтора и лимиты.
 */
class SecureChannelTest {

    @Test
    fun `сообщение доходит до второй стороны`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true)
        val responder = JvmSecureChannelFactory.create(secret, initiator = false)

        val frame = initiator.seal("привет".toByteArray())

        assertContentEquals("привет".toByteArray(), responder.open(frame))
    }

    @Test
    fun `сообщение не читается без общего секрета`() {
        val initiator = JvmSecureChannelFactory.create(ByteArray(32) { it.toByte() }, initiator = true)
        val stranger = JvmSecureChannelFactory.create(ByteArray(32) { (it + 1).toByte() }, initiator = false)

        val frame = initiator.seal("секрет".toByteArray())

        assertFailsWith<PairingError.ChannelIntegrity> { stranger.open(frame) }
    }

    @Test
    fun `подмена байта в кадре обнаруживается`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true)
        val responder = JvmSecureChannelFactory.create(secret, initiator = false)

        val frame = initiator.seal("профиль".toByteArray())
        frame[frame.size - 1] = (frame[frame.size - 1] + 1).toByte()

        assertFailsWith<PairingError.ChannelIntegrity> { responder.open(frame) }
    }

    @Test
    fun `повтор кадра отвергается`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true)
        val responder = JvmSecureChannelFactory.create(secret, initiator = false)

        val frame = initiator.seal("один раз".toByteArray())
        responder.open(frame)

        assertFailsWith<PairingError.ChannelIntegrity> { responder.open(frame) }
    }

    @Test
    fun `кадры принимаются строго по порядку`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true)
        val responder = JvmSecureChannelFactory.create(secret, initiator = false)

        val first = initiator.seal("первый".toByteArray())
        val second = initiator.seal("второй".toByteArray())

        // Второй кадр приходит раньше первого: это переупорядочивание,
        // и оно недопустимо.
        assertFailsWith<PairingError.ChannelIntegrity> { responder.open(second) }
        assertContentEquals("первый".toByteArray(), responder.open(first))
    }

    @Test
    fun `кадр больше предельного размера отвергается`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true, maxFrameBytes = 64)

        val error = assertFailsWith<PairingError.FrameTooLarge> {
            initiator.seal(ByteArray(128))
        }

        assertTrue(error.message!!.contains("превышает"))
    }

    @Test
    fun `ключи направлений различаются`() {
        val keys = SecureChannel.deriveKeys(ByteArray(32) { it.toByte() })

        assertTrue(!keys.sendingKey.contentEquals(keys.receivingKey))
        assertTrue(!keys.sendingNoncePrefix.contentEquals(keys.receivingNoncePrefix))
    }

    @Test
    fun `расшифровка своего сообщения невозможна`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true)

        val frame = initiator.seal("своё".toByteArray())

        // Отправитель не может расшифровать собственный кадр: ключи
        // направлений разные.
        assertFailsWith<PairingError.ChannelIntegrity> { initiator.open(frame) }
    }

    @Test
    fun `аутентифицированные данные проверяются`() {
        val secret = ByteArray(32) { it.toByte() }
        val initiator = JvmSecureChannelFactory.create(secret, initiator = true)
        val responder = JvmSecureChannelFactory.create(secret, initiator = false)

        val frame = initiator.seal("данные".toByteArray(), associatedData = "операция-1".toByteArray())

        assertFailsWith<PairingError.ChannelIntegrity> {
            responder.open(frame, associatedData = "операция-2".toByteArray())
        }
    }
}
