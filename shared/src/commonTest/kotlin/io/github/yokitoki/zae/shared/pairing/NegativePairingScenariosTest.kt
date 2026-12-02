package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Негативные сценарии сопряжения.
 *
 * Во всех случаях приложение обязано выйти из операции с понятным
 * сообщением, а не остаться в зависшем состоянии: сессия закрыта,
 * временные данные сброшены, профиль не импортирован.
 */
class NegativePairingScenariosTest {

    @Test
    fun `неверный код закрывает сессию`() {
        val initiator = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = ByteArray(32) { it.toByte() },
            clock = { 0L },
        )
        val responder = PairingSession(
            role = PakeRole.Responder,
            localDeviceId = ByteArray(32) { (it + 64).toByte() },
            clock = { 0L },
        )

        // Стороны используют разные коды: рукопожатие не состоится.
        val initiatorHello = initiator.startAttempt(PairingCode("111111"))
        val responderHello = responder.startAttempt(PairingCode("222222"))
        val initiatorElement = initiator.onPeerMessage(responderHello)!!
        responder.onPeerMessage(initiatorHello)
        val responderElement = responder.onPeerMessage(initiatorElement)!!

        assertFailsWith<PairingError.WrongCode> {
            initiator.onPeerMessage(responderElement)
        }
        assertTrue(initiator.sharedKey == null)
    }

    @Test
    fun `превышение лимита попыток закрывает сессию`() {
        val session = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = ByteArray(32) { it.toByte() },
            maxAttempts = 2,
        )

        session.startAttempt(PairingCode("111111"))
        session.startAttempt(PairingCode("222222"))

        assertFailsWith<PairingError.AttemptLimitExceeded> {
            session.startAttempt(PairingCode("333333"))
        }
        assertTrue(session.isClosed)
    }

    @Test
    fun `обрыв канала в середине передачи не оставляет профиль`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        val content = "client\nremote vpn.example.com 1194\n".toByteArray()
        val messages = ProfileSender.prepare(content, Sha256.hash(content), "work.ovpn")

        receiver.begin("device-sender")
        // Передача обрывается: принят заголовок, но не все части.
        receiver.accept(messages.first())

        assertFailsWith<PairingError.ChannelIntegrity> { receiver.finish() }
        assertTrue(metadataStore.all().isEmpty())
        assertTrue(storage.list().isEmpty())
    }

    @Test
    fun `недоступность отправителя обнаруживается по таймауту`() {
        var now = 0L
        val session = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = ByteArray(32) { it.toByte() },
            timeoutMillis = 1000L,
            clock = { now },
        )

        session.startAttempt(PairingCode("123456"))
        now = 5000L

        assertFailsWith<PairingError.SessionTimeout> {
            session.startAttempt(PairingCode("123456"))
        }
        assertTrue(session.isClosed)
    }

    @Test
    fun `после неверного кода канал не создаётся`() {
        val session = PairingSession(
            role = PakeRole.Responder,
            localDeviceId = ByteArray(32) { it.toByte() },
        )

        session.startAttempt(PairingCode("111111"))

        assertTrue(session.sharedKey == null)
    }

    @Test
    fun `прерванный приём освобождает состояние`() {
        val receiver = ProfileReceiver(
            importer = ProfileImporter(MemoryProfileStorage(), MemoryMetadataStore()),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        receiver.begin("device-sender")
        receiver.accept(ProfileTransferFormat.encodeChunk(ByteArray(16)))
        receiver.abort()

        assertTrue(receiver.currentDeviceId == null)
        assertFailsWith<PairingError.ChannelIntegrity> { receiver.finish() }
    }
}
