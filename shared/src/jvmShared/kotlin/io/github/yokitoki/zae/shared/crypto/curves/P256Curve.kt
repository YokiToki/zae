package io.github.yokitoki.zae.shared.crypto.curves

import java.math.BigInteger

/**
 * Точка кривой NIST P-256 в аффинных координатах.
 *
 * Арифметика живёт в `jvmShared`: там доступен `java.math.BigInteger`,
 * а обе платформы проекта — JVM.
 */
sealed class P256Point {

    /** Нейтральный элемент группы. */
    data object Infinity : P256Point()

    /**
     * Точка с аффинными координатами.
     *
     * @param x координата X.
     * @param y координата Y.
     */
    data class Affine(val x: BigInteger, val y: BigInteger) : P256Point()
}

/**
 * Арифметика эллиптической кривой NIST P-256 (secp256r1).
 *
 * Параметры взяты из FIPS 186-4, раздел D.1.2.3.
 */
object P256Curve {

    /** Модуль поля. */
    val P: BigInteger = BigInteger(
        "ffffffff00000001000000000000000000000000ffffffffffffffffffffffff",
        16,
    )

    /** Коэффициент `a` уравнения кривой (равен `p - 3`). */
    val A: BigInteger = P.subtract(BigInteger.valueOf(3))

    /** Коэффициент `b` уравнения кривой. */
    val B: BigInteger = BigInteger(
        "5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b",
        16,
    )

    /** Порядок точки-генератора. */
    val N: BigInteger = BigInteger(
        "ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551",
        16,
    )

    /** Генератор группы. */
    val G: P256Point.Affine = P256Point.Affine(
        BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16),
        BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16),
    )

    /** Размер координаты в байтах. */
    const val COORDINATE_SIZE: Int = 32

    /**
     * Проверяет, что точка лежит на кривой.
     */
    fun isOnCurve(point: P256Point): Boolean {
        if (point is P256Point.Infinity) return true
        val affine = point as P256Point.Affine
        if (affine.x.signum() < 0 || affine.x >= P) return false
        if (affine.y.signum() < 0 || affine.y >= P) return false
        val left = affine.y.modPow(BigInteger.valueOf(2), P)
        val right = affine.x.modPow(BigInteger.valueOf(3), P)
            .add(A.multiply(affine.x))
            .add(B)
            .mod(P)
        return left == right
    }

    /**
     * Складывает две точки.
     */
    fun add(first: P256Point, second: P256Point): P256Point {
        if (first is P256Point.Infinity) return second
        if (second is P256Point.Infinity) return first

        val a = first as P256Point.Affine
        val b = second as P256Point.Affine

        if (a.x == b.x) {
            return if (a.y == b.y) double(a) else P256Point.Infinity
        }

        val lambda = b.y.subtract(a.y)
            .multiply(b.x.subtract(a.x).modInverse(P))
            .mod(P)
        val x = lambda.modPow(BigInteger.valueOf(2), P)
            .subtract(a.x)
            .subtract(b.x)
            .mod(P)
        val y = lambda.multiply(a.x.subtract(x)).subtract(a.y).mod(P)
        return P256Point.Affine(x, y)
    }

    /**
     * Вычитает точки: `first - second`.
     */
    fun subtract(first: P256Point, second: P256Point): P256Point {
        if (second is P256Point.Infinity) return first
        if (first is P256Point.Infinity) return second
        val affine = second as P256Point.Affine
        val negated = P256Point.Affine(affine.x, P.subtract(affine.y).mod(P))
        return add(first, negated)
    }

    /**
     * Удваивает точку.
     */
    fun double(point: P256Point): P256Point {
        if (point is P256Point.Infinity) return point
        val affine = point as P256Point.Affine
        if (affine.y.signum() == 0) return P256Point.Infinity

        // Наклон касательной: lambda = (3x^2 + a) / (2y).
        val lambda = affine.x.modPow(BigInteger.valueOf(2), P)
            .multiply(BigInteger.valueOf(3))
            .add(A)
            .multiply(affine.y.multiply(BigInteger.valueOf(2)).modInverse(P))
            .mod(P)
        val x = lambda.modPow(BigInteger.valueOf(2), P)
            .subtract(affine.x.multiply(BigInteger.valueOf(2)))
            .mod(P)
        val y = lambda.multiply(affine.x.subtract(x)).subtract(affine.y).mod(P)
        return P256Point.Affine(x, y)
    }

    /**
     * Умножает точку на скаляр.
     *
     * @param scalar множитель (по модулю порядка группы).
     * @param point умножаемая точка.
     */
    fun multiply(scalar: BigInteger, point: P256Point): P256Point {
        val k = scalar.mod(N)
        if (k.signum() == 0) return P256Point.Infinity
        var result: P256Point = P256Point.Infinity
        var addend = point
        var value = k
        while (value.signum() > 0) {
            if (value.testBit(0)) {
                result = add(result, addend)
            }
            addend = double(addend)
            value = value.shiftRight(1)
        }
        return result
    }

    /**
     * Проверяет, что точка принадлежит подгруппе простого порядка.
     *
     * Для P-256 кофактор равен единице, поэтому проверка сводится к
     * проверке порядка точки.
     */
    fun isInPrimeOrderSubgroup(point: P256Point): Boolean {
        if (point is P256Point.Infinity) return false
        return multiply(N, point) is P256Point.Infinity
    }
}
