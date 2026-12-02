package io.github.yokitoki.zae.shared.discovery

/**
 * Протокол обнаружения устройств ZAE по mDNS.
 *
 * Служба публикуется как `_zae._tcp` в домене `local.`.
 *
 * Через mDNS публикуется ровно два значения: имя устройства и версия
 * протокола. Профили, идентификаторы сессий и любые другие данные через
 * mDNS не передаются: протокол не аутентифицирован, поэтому любое
 * опубликованное значение видно любому участнику сети.
 */
object ZaeDiscoveryProtocol {

    /** Тип mDNS-службы ZAE. */
    const val SERVICE_TYPE: String = "_zae._tcp"

    /** Домен, в котором публикуется служба. */
    const val DOMAIN: String = "local."

    /**
     * Тип службы вместе с доменом.
     *
     * JmDNS разбирает тип по точкам и без домена получает другое имя
     * службы, поэтому для него используется полная запись.
     */
    const val SERVICE_TYPE_FULL: String = "$SERVICE_TYPE.$DOMAIN"

    /** Версия протокола обнаружения. */
    const val PROTOCOL_VERSION: Int = 1

    /** Ключ TXT-записи с именем устройства. */
    const val TXT_NAME_KEY: String = "name"

    /** Ключ TXT-записи с версией протокола. */
    const val TXT_VERSION_KEY: String = "v"

    /**
     * Собирает набор TXT-записей для публикации.
     *
     * В наборе ровно два элемента: имя устройства и версия протокола.
     *
     * @param displayName имя устройства.
     */
    fun buildAttributes(displayName: String): Map<String, String> = mapOf(
        TXT_NAME_KEY to displayName,
        TXT_VERSION_KEY to PROTOCOL_VERSION.toString(),
    )

    /**
     * Возвращает имя устройства из TXT-записей.
     *
     * @param attributes набор TXT-записей найденной службы.
     */
    fun displayNameOf(attributes: Map<String, String>): String? = attributes[TXT_NAME_KEY]

    /**
     * Возвращает версию протокола из TXT-записей.
     *
     * @param attributes набор TXT-записей найденной службы.
     */
    fun protocolVersionOf(attributes: Map<String, String>): Int? =
        attributes[TXT_VERSION_KEY]?.toIntOrNull()
}
