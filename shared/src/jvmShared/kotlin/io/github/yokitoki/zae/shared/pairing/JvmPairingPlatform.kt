package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.X25519KeyPairs
import io.github.yokitoki.zae.shared.crypto.curves.P256Curve
import io.github.yokitoki.zae.shared.crypto.curves.P256Point
import java.security.SecureRandom

/**
 * Криптографически стойкий источник случайных чисел JVM.
 *
 * Используется и на Android TV, и на macOS: `java.security.SecureRandom`
 * доступен на обеих платформах.
 */
internal object JvmSecureRandom : RandomSource {

    private val random = SecureRandom()

    override fun nextBytes(size: Int): ByteArray {
        require(size >= 0) { "Недопустимый размер" }
        val result = ByteArray(size)
        random.nextBytes(result)
        return result
    }

    override fun nextInt(bound: Int): Int {
        require(bound > 0) { "Граница должна быть положительной" }
        return random.nextInt(bound)
    }
}

/**
 * Источник случайных чисел платформы.
 */
actual fun secureRandomSource(): RandomSource = JvmSecureRandom

/**
 * Текущее время платформы.
 */
actual fun currentTimeMillis(): Long = System.currentTimeMillis()

/**
 * Генератор пары ключей устройства.
 *
 * На JVM используется X25519; если алгоритма нет в провайдере
 * (Android API 28–32), включается документированный запасной вариант.
 */
actual object DeviceKeyPairFactory {

    actual fun generate(): DeviceKeyPair = X25519KeyPairs.generate()
}

/**
 * Самопроверка группы PAKE.
 *
 * Проверяются свойства, на которых держится стойкость SPAKE2: точки `M`
 * и `N` лежат на кривой, принадлежат подгруппе простого порядка и не
 * совпадают с нейтральным элементом.
 */
actual fun spake2GroupSelfCheck(): List<String> {
    val problems = mutableListOf<String>()

    listOf("M" to Spake2Engine.M, "N" to Spake2Engine.N).forEach { (name, point) ->
        if (!P256Curve.isOnCurve(point)) {
            problems += "Точка $name не лежит на кривой P-256"
        }
        if (!P256Curve.isInPrimeOrderSubgroup(point)) {
            problems += "Точка $name не принадлежит подгруппе простого порядка"
        }
        if (point is P256Point.Infinity) {
            problems += "Точка $name нейтральна"
        }
    }

    // Точки M и N должны быть разными: иначе протокол вырождается.
    if (Spake2Engine.M == Spake2Engine.N) {
        problems += "Точки M и N совпадают"
    }

    return problems
}

/**
 * Создание рукопожатия PAKE.
 */
actual object PakeHandshakeFactory {

    actual fun create(
        role: PakeRole,
        code: PairingCode,
        localDeviceId: ByteArray,
        sessionNonce: ByteArray,
        ephemeralScalar: ByteArray?,
    ): PakeHandshake = Spake2Handshake(
        role = role,
        code = code,
        localDeviceId = localDeviceId,
        localNonce = sessionNonce,
        ephemeralScalar = ephemeralScalar,
    )
}
