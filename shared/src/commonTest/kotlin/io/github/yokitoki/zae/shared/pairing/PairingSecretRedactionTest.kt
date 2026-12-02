package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Hex
import io.github.yokitoki.zae.shared.diagnostics.SecretRedactor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверка защиты секретов сопряжения.
 *
 * Код сопряжения и производные от него ключи не должны попадать в
 * строковые представления объектов, в журналы и в отчёты об ошибках.
 */
class PairingSecretRedactionTest {

    @Test
    fun `код сопряжения не попадает в строковое представление`() {
        val code = PairingCode("427319")
        val text = code.toString()
        assertFalse(text.contains("427319"), "Код сопряжения попал в строковое представление: $text")
        assertTrue(text.contains("***"))
    }

    @Test
    fun `код сопряжения не попадает в представление сессии`() {
        val session = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = PakeTestSupport.deviceId(0),
            clock = { 0L },
        )
        session.startAttempt(PairingCode("427319"))

        val text = session.toString()
        assertFalse(text.contains("427319"), "Код сопряжения попал в представление сессии: $text")
    }

    @Test
    fun `общий ключ не попадает в представление сессии`() {
        val code = PairingCode("427319")
        val initiator = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = PakeTestSupport.deviceId(0),
            clock = { 0L },
        )
        val responder = PairingSession(
            role = PakeRole.Responder,
            localDeviceId = PakeTestSupport.deviceId(64),
            clock = { 0L },
        )
        PakeTestSupport.exchange(initiator, responder, code)

        val key = initiator.sharedKey!!
        val text = initiator.toString()
        assertFalse(text.contains(Hex.encode(key)), "Ключ попал в представление сессии: $text")
        assertFalse(text.contains(Hex.encode(key).substring(0, 16)))
    }

    @Test
    fun `секретный ключ устройства не попадает в представление пары ключей`() {
        val pair = DeviceKeyPair(
            publicKey = ByteArray(32) { 1 },
            secretKey = ByteArray(32) { 2 },
        )
        val text = pair.toString()
        assertFalse(text.contains(Hex.encode(pair.secretKey)))
        assertFalse(text.contains("0202020202020202020202020202020202020202020202020202020202020202"))
        assertTrue(text.contains("***"))
    }

    @Test
    fun `маскировщик закрывает код сопряжения в журнале`() {
        val code = PairingCode("427319")
        val line = "Неверный код сопряжения: ${code.digits}"
        val redacted = SecretRedactor.redact(line, knownSecrets = listOf(code.digits))
        assertFalse(redacted.contains("427319"), "Код сопряжения не закрыт: $redacted")
    }

    @Test
    fun `маскировщик закрывает ключ сессии в журнале`() {
        val code = PairingCode("427319")
        val initiator = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = PakeTestSupport.deviceId(0),
            clock = { 0L },
        )
        val responder = PairingSession(
            role = PakeRole.Responder,
            localDeviceId = PakeTestSupport.deviceId(64),
            clock = { 0L },
        )
        PakeTestSupport.exchange(initiator, responder, code)

        val key = Hex.encode(initiator.sharedKey!!)
        val line = "Ключ сессии: $key"
        val redacted = SecretRedactor.redact(line, knownSecrets = listOf(key))
        assertFalse(redacted.contains(key), "Ключ сессии не закрыт: $redacted")
    }

    @Test
    fun `ошибки сопряжения не содержат код и ключи`() {
        val code = PairingCode("427319")
        val errors = listOf(
            PairingError.WrongCode(),
            PairingError.AttemptLimitExceeded(5),
            PairingError.SessionTimeout(1_000),
        )
        errors.forEach { error ->
            val text = error.message.orEmpty()
            assertFalse(text.contains("427319"), "Код попал в текст ошибки: $text")
        }
    }

    @Test
    fun `секреты не попадают в экспорт диагностики`() {
        val code = PairingCode("427319")
        val session = PairingSession(
            role = PakeRole.Initiator,
            localDeviceId = PakeTestSupport.deviceId(0),
            clock = { 0L },
        )
        session.startAttempt(code)

        val exported = SecretRedactor.redactAll(
            listOf(session.toString(), code.toString()),
            knownSecrets = listOf(code.digits),
        )
        exported.forEach { line ->
            assertFalse(line.contains("427319"), "Код попал в экспорт: $line")
        }
        assertEquals(exported.size, 2)
    }
}
