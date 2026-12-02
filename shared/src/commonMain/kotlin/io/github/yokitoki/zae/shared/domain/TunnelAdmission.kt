package io.github.yokitoki.zae.shared.domain

/**
 * Правило допуска подключений.
 *
 * Инвариант туннелей: одновременно работает не более одного полного
 * туннеля, остальные — раздельные. Проверка выполняется в домене, до
 * обращения к ядру, чтобы второе подключение отклонялось без побочных
 * эффектов: работающий туннель остаётся нетронутым.
 */
object TunnelAdmission {

    /**
     * Проверяет, можно ли поднять туннель профиля [profile].
     *
     * @param profile профиль, который пользователь хочет подключить.
     * @param activeTunnelTypes типы уже работающих туннелей.
     * @param activeProfileId профиль работающего полного туннеля, если он есть.
     * @throws MultipleFullTunnelError если полный туннель уже занят.
     */
    fun requireAdmissible(
        profile: Profile,
        activeTunnelTypes: List<TunnelType>,
        activeProfileId: ProfileId? = null,
    ) {
        if (!profile.tunnelType.isFullTunnel) {
            return
        }
        if (activeTunnelTypes.none { it.isFullTunnel }) {
            return
        }
        throw DomainError.MultipleFullTunnelError(
            activeProfileId ?: ProfileId("неизвестный профиль"),
        )
    }

    /**
     * Возвращает признак того, что подключение допустимо, вместо ошибки.
     */
    fun isAdmissible(
        profile: Profile,
        activeTunnelTypes: List<TunnelType>,
    ): Boolean =
        !profile.tunnelType.isFullTunnel || activeTunnelTypes.none { it.isFullTunnel }
}
