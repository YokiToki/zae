package io.github.yokitoki.zae.shared.discovery

/**
 * Результат публикации службы обнаружения.
 *
 * Описывает только то, что видно в сети: имя устройства, адрес и
 * версию протокола. Никаких профилей и сессий здесь быть не может.
 *
 * @property id идентификатор опубликованного экземпляра службы.
 * @property displayName опубликованное имя устройства.
 * @property port порт, на котором опубликована служба.
 * @property protocolVersion версия протокола обнаружения.
 */
data class DiscoveryRegistration(
    val id: String,
    val displayName: String,
    val port: Int,
    val protocolVersion: Int,
)
