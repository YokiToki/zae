package io.github.yokitoki.zae.shared.crypto

/**
 * SHA-256 в общем коде, без платформенных API.
 *
 * Причина именно такой реализации: поведение должно быть одинаковым на
 * Android TV и macOS, а проверка — обычными тестами в `commonTest`.
 * Платформенные реализации дают тот же результат, но требуют отдельного
 * теста на каждой платформе.
 *
 * Реализация следует FIPS 180-4 (раздел 6.2).
 */
object Sha256 {

    /** Размер хеша в байтах. */
    const val DIGEST_SIZE: Int = 32

    /** Размер блока в байтах. */
    const val BLOCK_SIZE: Int = 64

    /** Константы раунда сжатия. */
    private val K = intArrayOf(
        0x428a2f98.toInt(), 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(),
        0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3,
        0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc,
        0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(),
        0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13,
        0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(),
        0xa2bfe8a1.toInt(), 0xa81a664b.toInt(), 0xc24b8b70.toInt(), 0xc76c51a3.toInt(),
        0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5,
        0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(),
        0x90befffa.toInt(), 0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )

    /**
     * Считает хеш всего массива.
     *
     * @param data данные для хеширования.
     * @return хеш длиной 32 байта.
     */
    fun digest(data: ByteArray): ByteArray = digest(data, 0, data.size)

    /**
     * Считает хеш части массива.
     *
     * @param data данные для хеширования.
     * @param offset смещение начала данных.
     * @param length длина данных.
     * @return хеш длиной 32 байта.
     */
    fun digest(data: ByteArray, offset: Int, length: Int): ByteArray {
        require(offset >= 0 && length >= 0 && offset + length <= data.size) {
            "Некорректный диапазон данных для хеширования"
        }

        val state = intArrayOf(
            0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(),
            0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19,
        )
        val block = IntArray(16)
        val schedule = IntArray(64)

        val fullBlocks = length / BLOCK_SIZE
        var cursor = offset
        for (i in 0 until fullBlocks) {
            readBlock(data, cursor, block)
            compress(state, block, schedule)
            cursor += BLOCK_SIZE
        }

        // Остаток данных дополняется нулями, единицей `0x80` и длиной
        // сообщения в битах (8 байт, big-endian).
        val rest = length - fullBlocks * BLOCK_SIZE
        val tailSize = if (rest < 56) BLOCK_SIZE else BLOCK_SIZE * 2
        val tail = ByteArray(tailSize)
        for (i in 0 until rest) {
            tail[i] = data[cursor + i]
        }
        tail[rest] = 0x80.toByte()
        val bitLength = length.toLong() * 8
        for (i in 0 until 8) {
            tail[tailSize - 1 - i] = ((bitLength ushr (8 * i)) and 0xFF).toByte()
        }
        for (i in 0 until tailSize step BLOCK_SIZE) {
            readBlock(tail, i, block)
            compress(state, block, schedule)
        }

        val result = ByteArray(DIGEST_SIZE)
        for (i in 0 until 8) {
            result[i * 4] = (state[i] ushr 24).toByte()
            result[i * 4 + 1] = (state[i] ushr 16).toByte()
            result[i * 4 + 2] = (state[i] ushr 8).toByte()
            result[i * 4 + 3] = state[i].toByte()
        }
        return result
    }

    /**
     * Считает хеш строки в кодировке UTF-8.
     */
    fun digest(text: String): ByteArray = digest(text.toByteArray(Charsets.UTF_8))

    /**
     * Считает хеш всего массива.
     *
     * Имя `hash` — основной способ вызова: остальной код опирается на него.
     *
     * @param data данные для хеширования.
     * @return хеш длиной 32 байта.
     */
    fun hash(data: ByteArray): ByteArray = digest(data)

    /**
     * Считает HMAC-SHA256 над данными.
     *
     * @param key ключ.
     * @param data данные.
     * @return MAC длиной 32 байта.
     */
    fun hmac(key: ByteArray, data: ByteArray): ByteArray = HmacSha256.mac(key, data)

    /**
     * Выводит ключевой материал через HKDF-SHA256.
     *
     * @param ikm входной ключевой материал.
     * @param salt соль.
     * @param info контекст (метка).
     * @param length длина результата в байтах.
     */
    fun hkdf(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int = HkdfSha256.KEY_SIZE,
    ): ByteArray = HkdfSha256.derive(ikm, salt, info, length)

    private fun readBlock(source: ByteArray, offset: Int, target: IntArray) {
        for (i in 0 until 16) {
            val base = offset + i * 4
            target[i] = ((source[base].toInt() and 0xFF) shl 24) or
                ((source[base + 1].toInt() and 0xFF) shl 16) or
                ((source[base + 2].toInt() and 0xFF) shl 8) or
                (source[base + 3].toInt() and 0xFF)
        }
    }

    private fun compress(state: IntArray, block: IntArray, schedule: IntArray) {
        for (i in 0 until 16) {
            schedule[i] = block[i]
        }
        for (i in 16 until 64) {
            val s0 = rotr(schedule[i - 15], 7) xor rotr(schedule[i - 15], 18) xor (schedule[i - 15] ushr 3)
            val s1 = rotr(schedule[i - 2], 17) xor rotr(schedule[i - 2], 19) xor (schedule[i - 2] ushr 10)
            schedule[i] = schedule[i - 16] + s0 + schedule[i - 7] + s1
        }

        var a = state[0]
        var b = state[1]
        var c = state[2]
        var d = state[3]
        var e = state[4]
        var f = state[5]
        var g = state[6]
        var h = state[7]

        for (i in 0 until 64) {
            val s1 = rotr(e, 6) xor rotr(e, 11) xor rotr(e, 25)
            val ch = (e and f) xor (e.inv() and g)
            val temp1 = h + s1 + ch + K[i] + schedule[i]
            val s0 = rotr(a, 2) xor rotr(a, 13) xor rotr(a, 22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val temp2 = s0 + maj

            h = g
            g = f
            f = e
            e = d + temp1
            d = c
            c = b
            b = a
            a = temp1 + temp2
        }

        state[0] += a
        state[1] += b
        state[2] += c
        state[3] += d
        state[4] += e
        state[5] += f
        state[6] += g
        state[7] += h
    }

    private fun rotr(value: Int, bits: Int): Int = (value ushr bits) or (value shl (32 - bits))
}

/**
 * HMAC-SHA256 (RFC 2104, FIPS 198-1).
 */
object HmacSha256 {

    /** РазMAC-а в байтах. */
    const val MAC_SIZE: Int = 32

    /**
     * Считает HMAC-SHA256.
     *
     * @param key ключ (любой длины; длиннее блока — предварительно хешируется).
     * @param data данные.
     * @return MAC длиной 32 байта.
     */
    fun mac(key: ByteArray, data: ByteArray): ByteArray {
        val normalized = if (key.size > Sha256.BLOCK_SIZE) Sha256.digest(key) else key

        val inner = ByteArray(Sha256.BLOCK_SIZE)
        val outer = ByteArray(Sha256.BLOCK_SIZE)
        for (i in inner.indices) {
            inner[i] = 0x36
            outer[i] = 0x5c
        }
        for (i in normalized.indices) {
            inner[i] = (inner[i].toInt() xor normalized[i].toInt()).toByte()
            outer[i] = (outer[i].toInt() xor normalized[i].toInt()).toByte()
        }

        val innerDigest = Sha256.digest(inner + data)
        return Sha256.digest(outer + innerDigest)
    }
}

/**
 * HKDF-SHA256 (RFC 5869).
 *
 * HKDF применяется там, где нужен ключевой материал из секрета с
 * привязкой к контексту: вывод пароля SPAKE2, ключи направлений
 * защищённого канала, ключ подтверждения.
 */
object HkdfSha256 {

    /** Длина псевдослучайного ключа в байтах. */
    const val KEY_SIZE: Int = 32

    /**
     * Шаг `extract`: извлекает псевдослучайный ключ из входного ключевого
     * материала и соли.
     */
    fun extract(salt: ByteArray, ikm: ByteArray): ByteArray =
        HmacSha256.mac(salt, ikm)

    /**
     * Шаг `expand`: растягивает псевдослучайный ключ в материал нужной длины.
     *
     * @param prk псевдослучайный ключ.
     * @param info контекст (метка).
     * @param length длина результата в байтах (не больше 255 * 32).
     */
    fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length >= 0 && length <= 255 * Sha256.DIGEST_SIZE) {
            "Недопустимая длина материала ключа: $length"
        }
        val result = ByteArray(length)
        var block = ByteArray(0)
        var counter = 1
        var position = 0
        while (position < length) {
            block = HmacSha256.mac(prk, block + info + byteArrayOf(counter.toByte()))
            val take = minOf(Sha256.DIGEST_SIZE, length - position)
            block.copyInto(result, position, 0, take)
            position += take
            counter++
        }
        return result
    }

    /**
     * Полный цикл `extract` + `expand`.
     *
     * @param ikm входной ключевой материал.
     * @param salt соль (может быть пустой).
     * @param info контекст (метка).
     * @param length длина результата в байтах.
     */
    fun derive(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        length: Int = KEY_SIZE,
    ): ByteArray = expand(extract(salt, ikm), info, length)
}
