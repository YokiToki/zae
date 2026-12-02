package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Hex
import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.crypto.curves.P256Curve
import io.github.yokitoki.zae.shared.crypto.curves.P256Point
import io.github.yokitoki.zae.shared.crypto.curves.Sec1Codec
import java.math.BigInteger
import java.security.SecureRandom

/**
 * Ядро SPAKE2 над NIST P-256.
 *
 * Протокол взят из `draft-irtf-cfrg-spake2-03`:
 *
 * - инициатор `A` выбирает случайное `x`, считает `T = wM + X`, где
 *   `X = xG`, и отправляет `T`;
 * - ответчик `B` выбирает случайное `y`, считает `S = wN + Y`, где
 *   `Y = yG`, и отправляет `S`;
 * - общий элемент `K` считается как `x(S - wN)` у инициатора и
 *   `y(T - wM)` у ответчика; обе стороны получают одно и то же значение
 *   `K = xyG`;
 * - из транскрипта выводится ключ `K' = H(len(A)||A||len(B)||B||len(S)||S||
 *   len(T)||T||len(K)||K||len(w)||w)`.
 *
 * Отличия от документа (зафиксированы проектным решением D5):
 *
 * - пароль не используется напрямую, а выводится через HKDF-SHA256 из
 *   кода сопряжения: `w = HKDF-SHA256(code, salt, "zae/spake2/w")`;
 * - поверх SPAKE2 добавлено ключевое подтверждение: каждая сторона
 *   считает MAC-SHA256 над транскриптом и своей меткой роли.
 */
object Spake2Engine {

    /**
     * Точка `M` из `draft-irtf-cfrg-spake2-03`, раздел «Table of points».
     *
     * Значение приведено как есть из документа (сжатое представление
     * SEC1): его дискретный логарифм никому не известен, что и требуется
     * для стойкости SPAKE2.
     */
    val M: P256Point = Sec1Codec.decode(
        Hex.decodeOrNull("02886e2f97ace46e55ba9dd7242579f2993b64e16ef3dcab95afd497333d8fa12f")!!,
    )

    /**
     * Точка `N` из `draft-irtf-cfrg-spake2-03`, раздел «Table of points».
     */
    val N: P256Point = Sec1Codec.decode(
        Hex.decodeOrNull("03d8bbd6c639c62937b04d997f38c3770719c629d7014d49a24b4f98baa1292b49")!!,
    )

    /** Метка вывода пароля в элемент группы. */
    const val W_INFO: String = "zae/spake2/w"

    /** Метка вывода ключа подтверждения. */
    const val MAC_INFO: String = "zae/spake2/mac"

    /** Метка вывода общего ключа сессии. */
    const val KEY_INFO: String = "zae/spake2/key"

    /** Размер скаляра пароля в байтах. */
    const val SCALAR_SIZE: Int = 32

    private val random = SecureRandom()

    /**
     * Соль сессии: она должна быть одинаковой у обеих сторон, поэтому
     * строится из идентификаторов устройств в фиксированном порядке
     * (сначала инициатор, затем ответчик).
     *
     * @param initiatorId идентификатор инициатора.
     * @param responderId идентификатор ответчика.
     */
    fun sessionSalt(initiatorId: ByteArray, responderId: ByteArray): ByteArray {
        val buffer = ByteArray(8 + initiatorId.size + 8 + responderId.size)
        var offset = 0
        writeLength(buffer, offset, initiatorId.size)
        offset += 8
        initiatorId.copyInto(buffer, offset)
        offset += initiatorId.size
        writeLength(buffer, offset, responderId.size)
        offset += 8
        responderId.copyInto(buffer, offset)
        return Sha256.hash(buffer)
    }

    /**
     * Выводит из кода сопряжения скаляр `w` группы.
     *
     * @param code код сопряжения.
     * @param salt соль сессии.
     * @return скаляр по модулю порядка группы.
     */
    fun derivePasswordScalar(code: PairingCode, salt: ByteArray): BigInteger {
        val material = Sha256.hkdf(
            ikm = code.digits.toByteArray(Charsets.UTF_8),
            salt = salt,
            info = W_INFO.toByteArray(Charsets.UTF_8),
            length = SCALAR_SIZE,
        )
        val value = BigInteger(1, material).mod(P256Curve.N)
        return if (value.signum() == 0) BigInteger.ONE else value
    }

    /**
     * Кодирует скаляр 32 байтами (big-endian) — так он попадает в
     * транскрипт.
     */
    fun encodeScalar(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        val result = ByteArray(SCALAR_SIZE)
        val start = if (bytes.size > SCALAR_SIZE) 1 else 0
        val length = bytes.size - start
        bytes.copyInto(result, SCALAR_SIZE - length, start, bytes.size)
        return result
    }

    /**
     * Случайный скаляр из диапазона `[1, n - 1]`.
     *
     * Эфемерные секреты не переиспользуются: переиспользование открывает
     * словарную атаку (см. раздел «Security Considerations» документа).
     */
    fun randomScalar(): BigInteger {
        val buffer = ByteArray(SCALAR_SIZE)
        while (true) {
            random.nextBytes(buffer)
            val value = BigInteger(1, buffer).mod(P256Curve.N)
            if (value.signum() != 0) return value
        }
    }

    /**
     * Считает `T = wM + xG` — элемент, который отправляет инициатор.
     */
    fun initiatorElement(w: BigInteger, x: BigInteger): P256Point =
        P256Curve.add(P256Curve.multiply(w, M), P256Curve.multiply(x, P256Curve.G))

    /**
     * Считает `S = wN + yG` — элемент, который отправляет ответчик.
     */
    fun responderElement(w: BigInteger, y: BigInteger): P256Point =
        P256Curve.add(P256Curve.multiply(w, N), P256Curve.multiply(y, P256Curve.G))

    /**
     * Считает общий элемент `K = x(S - wN)` на стороне инициатора.
     */
    fun sharedElementInitiator(x: BigInteger, w: BigInteger, s: P256Point): P256Point =
        P256Curve.multiply(x, P256Curve.subtract(s, P256Curve.multiply(w, N)))

    /**
     * Считает общий элемент `K = y(T - wM)` на стороне ответчика.
     */
    fun sharedElementResponder(y: BigInteger, w: BigInteger, t: P256Point): P256Point =
        P256Curve.multiply(y, P256Curve.subtract(t, P256Curve.multiply(w, M)))

    /**
     * Собирает транскрипт протокола.
     *
     * Формат взят из документа: `len(A)||A||len(B)||B||len(S)||S||len(T)||T||
     * len(K)||K||len(w)||w`, где все длины — восемь байт little-endian.
     *
     * @param initiatorId идентификатор инициатора (`A`).
     * @param responderId идентификатор ответчика (`B`).
     * @param s элемент ответчика (`S`).
     * @param t элемент инициатора (`T`).
     * @param k общий элемент (`K`).
     * @param w скаляр пароля.
     */
    fun transcript(
        initiatorId: ByteArray,
        responderId: ByteArray,
        s: ByteArray,
        t: ByteArray,
        k: ByteArray,
        w: ByteArray,
    ): ByteArray {
        val buffer = ByteArray(
            8 + initiatorId.size +
                8 + responderId.size +
                8 + s.size +
                8 + t.size +
                8 + k.size +
                8 + w.size,
        )
        var offset = 0
        offset = append(buffer, offset, initiatorId)
        offset = append(buffer, offset, responderId)
        offset = append(buffer, offset, s)
        offset = append(buffer, offset, t)
        offset = append(buffer, offset, k)
        append(buffer, offset, w)
        return buffer
    }

    /**
     * Выводит ключ подтверждения из транскрипта.
     */
    fun confirmationKey(transcript: ByteArray, salt: ByteArray): ByteArray =
        Sha256.hkdf(
            ikm = Sha256.hash(transcript),
            salt = salt,
            info = MAC_INFO.toByteArray(Charsets.UTF_8),
            length = Sha256.DIGEST_SIZE,
        )

    /**
     * Выводит общий ключ сессии из транскрипта.
     */
    fun sessionKey(transcript: ByteArray, salt: ByteArray): ByteArray =
        Sha256.hkdf(
            ikm = Sha256.hash(transcript),
            salt = salt,
            info = KEY_INFO.toByteArray(Charsets.UTF_8),
            length = Sha256.DIGEST_SIZE,
        )

    /**
     * Считает MAC-SHA256 над транскриптом и меткой роли.
     */
    fun confirmationMac(
        transcript: ByteArray,
        confirmationKey: ByteArray,
        role: PakeRole,
    ): ByteArray = Sha256.hmac(
        confirmationKey,
        transcript + role.confirmationLabel.toByteArray(Charsets.UTF_8),
    )

    private fun append(buffer: ByteArray, offset: Int, data: ByteArray): Int {
        writeLength(buffer, offset, data.size)
        data.copyInto(buffer, offset + 8)
        return offset + 8 + data.size
    }

    private fun writeLength(buffer: ByteArray, offset: Int, length: Int) {
        var value = length.toLong()
        for (i in 0 until 8) {
            buffer[offset + i] = (value and 0xFF).toByte()
            value = value ushr 8
        }
    }
}
