package io.github.yokitoki.zae.shared.pairing

/**
 * Роль стороны в рукопожатии PAKE.
 *
 * Роль определяет порядок полей в транскрипте и метку ключевого
 * подтверждения: обе стороны считают транскрипт одинаково, но по-разному
 * его подписывают.
 */
enum class PakeRole {

    /** Инициатор: показывает код и первым отправляет свой элемент. */
    Initiator,

    /** Ответчик: вводит код и отвечает своим элементом. */
    Responder,
    ;

    /**
     * Метка роли в ключевом подтверждении.
     *
     * Метка входит в MAC, поэтому подтверждение одной стороны нельзя
     * выдать за подтверждение другой.
     */
    val confirmationLabel: String
        get() = "$PROTOCOL_LABEL/${name.lowercase()}"

    companion object {

        /** Метка протокола: отделяет этот PAKE от других применений. */
        const val PROTOCOL_LABEL: String = "zae/spake2/v1"
    }
}

/**
 * Формат сообщений протокола PAKE.
 *
 * Формат общий для обеих платформ и не зависит от криптографии: его
 * знает и отправитель, и получатель, и проверяющие тесты.
 *
 * Сообщение — один байт типа и полезная нагрузка:
 *
 * - `HELLO` — идентификатор устройства (32 байта) и nonce сессии
 *   (32 байта);
 * - `ELEMENT` — элемент группы инициатора (65 байт);
 * - `ELEMENT_WITH_CONFIRMATION` — элемент группы ответчика (65 байт) и его
 *   подтверждение (32 байта);
 * - `CONFIRMATION` — подтверждение инициатора (32 байта).
 */
object PakeMessage {

    /** Приветствие: идентификатор устройства и nonce сессии. */
    const val TYPE_HELLO: Byte = 0x01

    /** Элемент группы инициатора. */
    const val TYPE_ELEMENT: Byte = 0x02

    /** Элемент группы ответчика вместе с подтверждением. */
    const val TYPE_ELEMENT_WITH_CONFIRMATION: Byte = 0x03

    /** Подтверждение инициатора. */
    const val TYPE_CONFIRMATION: Byte = 0x04

    /** Размер идентификатора устройства в сообщении. */
    const val DEVICE_ID_SIZE: Int = 32

    /** Размер nonce сессии в сообщении. */
    const val NONCE_SIZE: Int = 32

    /** Размер элемента группы в несжатом виде (SEC1). */
    const val ELEMENT_SIZE: Int = 65

    /** Размер подтверждения (MAC). */
    const val CONFIRMATION_SIZE: Int = 32

    /**
     * Кодирует приветствие.
     */
    fun encodeHello(deviceId: ByteArray, nonce: ByteArray): ByteArray {
        require(deviceId.size == DEVICE_ID_SIZE) { "Некорректный идентификатор устройства" }
        require(nonce.size == NONCE_SIZE) { "Некорректный nonce сессии" }
        val message = ByteArray(1 + DEVICE_ID_SIZE + NONCE_SIZE)
        message[0] = TYPE_HELLO
        deviceId.copyInto(message, 1)
        nonce.copyInto(message, 1 + DEVICE_ID_SIZE)
        return message
    }

    /**
     * Разбирает приветствие.
     *
     * @return идентификатор устройства и nonce либо `null`, если сообщение
     *   не является приветствием.
     */
    fun decodeHello(message: ByteArray): Pair<ByteArray, ByteArray>? {
        if (message.size != 1 + DEVICE_ID_SIZE + NONCE_SIZE) return null
        if (message[0] != TYPE_HELLO) return null
        val deviceId = message.copyOfRange(1, 1 + DEVICE_ID_SIZE)
        val nonce = message.copyOfRange(1 + DEVICE_ID_SIZE, message.size)
        return deviceId to nonce
    }

    /**
     * Кодирует элемент группы.
     */
    fun encodeElement(element: ByteArray): ByteArray {
        require(element.size == ELEMENT_SIZE) { "Некорректный элемент группы" }
        val message = ByteArray(1 + ELEMENT_SIZE)
        message[0] = TYPE_ELEMENT
        element.copyInto(message, 1)
        return message
    }

    /**
     * Разбирает элемент группы.
     */
    fun decodeElement(message: ByteArray): ByteArray? {
        if (message.size != 1 + ELEMENT_SIZE) return null
        if (message[0] != TYPE_ELEMENT) return null
        return message.copyOfRange(1, message.size)
    }

    /**
     * Кодирует элемент группы вместе с подтверждением.
     */
    fun encodeElementWithConfirmation(element: ByteArray, confirmation: ByteArray): ByteArray {
        require(element.size == ELEMENT_SIZE) { "Некорректный элемент группы" }
        require(confirmation.size == CONFIRMATION_SIZE) { "Некорректное подтверждение" }
        val message = ByteArray(1 + ELEMENT_SIZE + CONFIRMATION_SIZE)
        message[0] = TYPE_ELEMENT_WITH_CONFIRMATION
        element.copyInto(message, 1)
        confirmation.copyInto(message, 1 + ELEMENT_SIZE)
        return message
    }

    /**
     * Разбирает элемент группы вместе с подтверждением.
     */
    fun decodeElementWithConfirmation(message: ByteArray): Pair<ByteArray, ByteArray>? {
        if (message.size != 1 + ELEMENT_SIZE + CONFIRMATION_SIZE) return null
        if (message[0] != TYPE_ELEMENT_WITH_CONFIRMATION) return null
        val element = message.copyOfRange(1, 1 + ELEMENT_SIZE)
        val confirmation = message.copyOfRange(1 + ELEMENT_SIZE, message.size)
        return element to confirmation
    }

    /**
     * Кодирует подтверждение.
     */
    fun encodeConfirmation(confirmation: ByteArray): ByteArray {
        require(confirmation.size == CONFIRMATION_SIZE) { "Некорректное подтверждение" }
        val message = ByteArray(1 + CONFIRMATION_SIZE)
        message[0] = TYPE_CONFIRMATION
        confirmation.copyInto(message, 1)
        return message
    }

    /**
     * Разбирает подтверждение.
     */
    fun decodeConfirmation(message: ByteArray): ByteArray? {
        if (message.size != 1 + CONFIRMATION_SIZE) return null
        if (message[0] != TYPE_CONFIRMATION) return null
        return message.copyOfRange(1, message.size)
    }
}

/**
 * Рукопожатие PAKE со стороны одной стороны.
 *
 * Интерфейс описывает только порядок сообщений: вся криптография
 * скрыта в реализации, а общий код управляет состоянием сессии.
 */
interface PakeHandshake {

    /** Роль стороны. */
    val role: PakeRole

    /**
     * Первое сообщение, которое нужно отправить партнёру.
     */
    fun firstMessage(): ByteArray

    /**
     * Обрабатывает сообщение партнёра.
     *
     * @param peerMessage входящее сообщение.
     * @return ответное сообщение, которое нужно отправить, либо `null`,
     *   если отвечать не нужно.
     * @throws PairingError.WrongCode если партнёр не подтвердил ключ:
     *   это означает неверный код сопряжения.
     */
    fun onPeerMessage(peerMessage: ByteArray): ByteArray?

    /**
     * Общий ключ сессии.
     *
     * Доступен только после успешного подтверждения ключа партнёром.
     */
    val sharedKey: ByteArray?

    /**
     * Уничтожает временные ключи.
     */
    fun destroy()
}

/**
 * Самопроверка группы, в которой работает PAKE.
 *
 * Арифметика кривой живёт в `jvmShared`, поэтому проверка вынесена в
 * `expect`: общий код получает только результат, а тесты в `commonTest`
 * могут убедиться, что параметры группы корректны.
 */
expect fun spake2GroupSelfCheck(): List<String>

/**
 * Создаёт рукопожатие PAKE.
 */
expect object PakeHandshakeFactory {

    /**
     * Создаёт рукопожатие для стороны с заданной ролью.
     *
     * @param role роль стороны.
     * @param code код сопряжения.
     * @param localDeviceId идентификатор своего устройства.
     * @param sessionNonce nonce сессии (32 байта).
     * @param ephemeralScalar заданный эфемерный секрет (32 байта) — только
     *   для проверки по эталонным векторам. В рабочем коде параметр
     *   остаётся `null`, и секрет выбирается случайно.
     */
    fun create(
        role: PakeRole,
        code: PairingCode,
        localDeviceId: ByteArray,
        sessionNonce: ByteArray,
        ephemeralScalar: ByteArray? = null,
    ): PakeHandshake
}
