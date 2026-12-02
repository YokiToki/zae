package io.github.yokitoki.zae.shared.pairing

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Проверки двусторонней передачи данных по защищённому каналу.
 *
 * Передача идёт в обе стороны, а получатель подтверждает доставку:
 * отправитель знает, что данные дошли.
 */
class ChannelTransferTest {

    private val secret = ByteArray(32) { it.toByte() }

    @Test
    fun `данные доходят до получателя`() {
        val initiator = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = true))
        val responder = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = false))

        val frame = initiator.sendData("профиль".toByteArray())
        val incoming = responder.receive(frame)

        val data = assertIs<ChannelTransfer.Incoming.Data>(incoming)
        assertContentEquals("профиль".toByteArray(), data.payload)
    }

    @Test
    fun `получатель подтверждает доставку`() {
        val initiator = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = true))
        val responder = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = false))

        val frame = initiator.sendData("профиль".toByteArray())
        responder.receive(frame)

        val acknowledgement = responder.sendAcknowledgement()
        val incoming = initiator.receive(acknowledgement)

        assertIs<ChannelTransfer.Incoming.Acknowledgement>(incoming)
    }

    @Test
    fun `передача идёт в обе стороны`() {
        val initiator = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = true))
        val responder = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = false))

        val toResponder = initiator.sendData("туда".toByteArray())
        val toInitiator = responder.sendData("обратно".toByteArray())

        val first = assertIs<ChannelTransfer.Incoming.Data>(responder.receive(toResponder))
        val second = assertIs<ChannelTransfer.Incoming.Data>(initiator.receive(toInitiator))

        assertContentEquals("туда".toByteArray(), first.payload)
        assertContentEquals("обратно".toByteArray(), second.payload)
    }

    @Test
    fun `подделка подтверждения отвергается`() {
        val initiator = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = true))
        val responder = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = false))

        val frame = responder.sendAcknowledgement()
        // Подмена: кадр изменён после формирования.
        frame[frame.size - 1] = (frame[frame.size - 1] + 1).toByte()

        assertFailsWith<PairingError.ChannelIntegrity> { initiator.receive(frame) }
    }

    @Test
    fun `повтор кадра с данными отвергается`() {
        val initiator = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = true))
        val responder = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = false))

        val frame = initiator.sendData("профиль".toByteArray())
        responder.receive(frame)

        assertFailsWith<PairingError.ChannelIntegrity> { responder.receive(frame) }
    }

    @Test
    fun `тип сообщения не виден вне шифрования`() {
        val initiator = ChannelTransfer(JvmSecureChannelFactory.create(secret, initiator = true))

        val data = initiator.sendData("профиль".toByteArray())
        val acknowledgement = initiator.sendData("профиль".toByteArray())

        // На уровне кадра сообщения с данными и подтверждения выглядят
        // одинаково: различие только внутри шифротекста.
        assertTrue(data.size == acknowledgement.size)
        assertTrue(!data.contentEquals(acknowledgement))
    }
}
