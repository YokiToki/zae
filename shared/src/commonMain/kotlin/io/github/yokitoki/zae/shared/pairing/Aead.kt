package io.github.yokitoki.zae.shared.pairing

/**
 * Симметричное шифрование с аутентификацией сообщения.
 *
 * Интерфейс абстрагирует AEAD от платформы: правила работы канала
 * (счётчики, защита от повтора, лимиты) одинаковы на обеих платформах и
 * проверяются обычными тестами, а сама реализация шифра берётся из
 * проверенной платформенной библиотеки.
 */
interface Aead {

    /**
     * Шифрует сообщение.
     *
     * @param nonce уникальный номер сообщения.
     * @param plaintext открытые данные.
     * @param associatedData данные, аутентифицируемые, но не шифруемые.
     * @return шифротекст с тегом аутентификации.
     */
    fun seal(nonce: ByteArray, plaintext: ByteArray, associatedData: ByteArray): ByteArray

    /**
     * Расшифровывает и проверяет сообщение.
     *
     * @param nonce уникальный номер сообщения.
     * @param ciphertext шифротекст с тегом аутентификации.
     * @param associatedData данные, аутентифицируемые, но не шифруемые.
     * @return открытые данные.
     * @throws IllegalArgumentException если тег аутентификации не сошёлся.
     */
    fun open(nonce: ByteArray, ciphertext: ByteArray, associatedData: ByteArray): ByteArray
}
