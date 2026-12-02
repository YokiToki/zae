package io.github.yokitoki.zae.shared.crypto.curves

import java.math.BigInteger

/**
 * Кодирование и разбор точек P-256 в формате SEC1.
 *
 * Поддерживаются сжатое (`0x02`/`0x03` + X) и несжатое (`0x04` + X + Y)
 * представления.
 */
object Sec1Codec {

    /** Префикс сжатой точки с чётной координатой Y. */
    const val COMPRESSED_EVEN: Byte = 0x02

    /** Префикс сжатой точки с нечётной координатой Y. */
    const val COMPRESSED_ODD: Byte = 0x03

    /** Префикс несжатой точки. */
    const val UNCOMPRESSED: Byte = 0x04

    /** Размер сжатой точки в байтах. */
    const val COMPRESSED_SIZE: Int = 33

    /** Размер несжатой точки в байтах. */
    const val UNCOMPRESSED_SIZE: Int = 65

    /**
     * Кодирует точку в несжатом виде.
     */
    fun encodeUncompressed(point: P256Point): ByteArray {
        val affine = point as? P256Point.Affine ?: throw IllegalArgumentException("Нейтральный элемент не кодируется")
        val result = ByteArray(UNCOMPRESSED_SIZE)
        result[0] = UNCOMPRESSED
        writeCoordinate(affine.x, result, 1)
        writeCoordinate(affine.y, result, 1 + P256Curve.COORDINATE_SIZE)
        return result
    }

    /**
     * Кодирует точку в сжатом виде.
     */
    fun encodeCompressed(point: P256Point): ByteArray {
        val affine = point as? P256Point.Affine ?: throw IllegalArgumentException("Нейтральный элемент не кодируется")
        val result = ByteArray(COMPRESSED_SIZE)
        result[0] = if (affine.y.testBit(0)) COMPRESSED_ODD else COMPRESSED_EVEN
        writeCoordinate(affine.x, result, 1)
        return result
    }

    /**
     * Разбирает точку в любом из поддерживаемых представлений.
     *
     * @param bytes данные точки.
     * @return точка кривой.
     * @throws IllegalArgumentException если данные не являются корректной
     *   точкой P-256.
     */
    fun decode(bytes: ByteArray): P256Point {
        require(bytes.isNotEmpty()) { "Пустые данные точки" }
        return when (bytes[0]) {
            UNCOMPRESSED -> decodeUncompressed(bytes)
            COMPRESSED_EVEN, COMPRESSED_ODD -> decodeCompressed(bytes)
            else -> throw IllegalArgumentException("Неизвестный формат точки")
        }
    }

    private fun decodeUncompressed(bytes: ByteArray): P256Point {
        require(bytes.size == UNCOMPRESSED_SIZE) { "Некорректный размер несжатой точки" }
        val x = readCoordinate(bytes, 1)
        val y = readCoordinate(bytes, 1 + P256Curve.COORDINATE_SIZE)
        val point = P256Point.Affine(x, y)
        require(P256Curve.isOnCurve(point)) { "Точка не лежит на кривой" }
        return point
    }

    private fun decodeCompressed(bytes: ByteArray): P256Point {
        require(bytes.size == COMPRESSED_SIZE) { "Некорректный размер сжатой точки" }
        val x = readCoordinate(bytes, 1)
        require(x < P256Curve.P) { "Координата X вне поля" }

        // y^2 = x^3 + a*x + b (mod p); для p = 3 (mod 4) корень берётся
        // возведением в степень (p + 1) / 4.
        val rhs = x.modPow(BigInteger.valueOf(3), P256Curve.P)
            .add(P256Curve.A.multiply(x))
            .add(P256Curve.B)
            .mod(P256Curve.P)
        val exponent = P256Curve.P.add(BigInteger.ONE).divide(BigInteger.valueOf(4))
        var y = rhs.modPow(exponent, P256Curve.P)
        if (y.modPow(BigInteger.valueOf(2), P256Curve.P) != rhs) {
            throw IllegalArgumentException("Точка не лежит на кривой")
        }
        val wantOdd = bytes[0] == COMPRESSED_ODD
        if (y.testBit(0) != wantOdd) {
            y = P256Curve.P.subtract(y)
        }
        val point = P256Point.Affine(x, y)
        require(P256Curve.isOnCurve(point)) { "Точка не лежит на кривой" }
        return point
    }

    private fun writeCoordinate(value: BigInteger, target: ByteArray, offset: Int) {
        val bytes = value.toByteArray()
        // `toByteArray` может вернуть лишний ведущий ноль — он не нужен.
        val start = if (bytes.size > P256Curve.COORDINATE_SIZE) 1 else 0
        val length = bytes.size - start
        bytes.copyInto(target, offset + P256Curve.COORDINATE_SIZE - length, start, bytes.size)
    }

    private fun readCoordinate(source: ByteArray, offset: Int): BigInteger =
        BigInteger(1, source.copyOfRange(offset, offset + P256Curve.COORDINATE_SIZE))
}
