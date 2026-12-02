package io.github.yokitoki.zae.shared.ovpn

import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.TunnelType

/**
 * Правила переключателя IPv6.
 *
 * Пользователь может разрешить IPv6 только в раздельном туннеле: в полном
 * туннеле весь трафик и так уходит в VPN, а IPv6 без адреса у провайдера
 * ушёл бы мимо туннеля в открытую сеть. Поэтому переключатель в полном
 * туннеле не показывается, а политика остаётся выключенной.
 *
 * Правила вынесены в отдельный объект без зависимостей от интерфейса и
 * хранилища: их проверяет обычный модульный тест, а держатель состояния и
 * экраны только вызывают их.
 */
object Ipv6TogglePolicy {

    /**
     * Показывается ли переключатель IPv6 для профиля.
     *
     * @param metadata метаданные профиля.
     * @return `true` для раздельного туннеля.
     */
    fun isToggleAvailable(metadata: ProfileMetadata): Boolean =
        metadata.tunnelType != TunnelType.FULL

    /**
     * Разрешён ли IPv6 после действия пользователя.
     *
     * Для полного туннеля ответ всегда отрицательный: явное разрешение
     * пользователя не отменяет блокировку, которая защищает от утечки
     * трафика.
     *
     * @param metadata метаданные профиля.
     * @param requested желаемое состояние переключателя.
     * @return итоговое состояние политики IPv6.
     */
    fun resolve(metadata: ProfileMetadata, requested: Boolean): Boolean =
        isToggleAvailable(metadata) && requested

    /**
     * Возвращает метаданные профиля с новым состоянием политики IPv6.
     *
     * @param metadata текущие метаданные.
     * @param allowed желаемое состояние переключателя.
     * @return метаданные с применённым правилом.
     */
    fun withIpv6(metadata: ProfileMetadata, allowed: Boolean): ProfileMetadata =
        metadata.copy(ipv6Allowed = resolve(metadata, allowed))

    /**
     * Переключает политику IPv6 профиля.
     *
     * @param metadata текущие метаданные.
     * @return метаданные с противоположным состоянием политики.
     */
    fun toggled(metadata: ProfileMetadata): ProfileMetadata =
        withIpv6(metadata, !metadata.ipv6Allowed)
}
