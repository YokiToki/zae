package io.github.yokitoki.zae.shared.ovpn

/**
 * Политика IPv6 для туннеля.
 *
 * Полный туннель перехватывает весь трафик, и IPv6 в нём по умолчанию
 * блокируется: у провайдера часто нет IPv6-адреса на точке входа, и
 * трафик ушёл бы в открытую сеть мимо туннеля. Раздельный туннель
 * оставляет IPv6 пользователю, но только по явному согласию.
 *
 * Политика выражена директивой `zae-ipv6 allow|block` в конфигурации.
 * Нативный слой разбирает её и удаляет перед передачей конфигурации ядру:
 * само ядро OpenVPN такую директиву не понимает, а неизвестная директива
 * приводит к фатальной ошибке.
 */
object Ipv6Policy {

    /**
     * Имя собственной директивы ZAE.
     */
    const val DIRECTIVE = "zae-ipv6"

    /**
     * Строка, включающая IPv6 для раздельного туннеля.
     */
    const val ALLOW = "$DIRECTIVE allow"

    /**
     * Строка, запрещающая IPv6.
     */
    const val BLOCK = "$DIRECTIVE block"

    /**
     * Добавляет директиву политики IPv6 в конфигурацию.
     *
     * Директива добавляется один раз: если профиль уже содержит её,
     * повторное добавление не нужно, а противоречащая строка заменяется.
     *
     * @param config исходная конфигурация.
     * @param allowed разрешён ли IPv6.
     * @return конфигурация с директивой политики.
     */
    fun apply(config: String, allowed: Boolean): String {
        val directive = if (allowed) ALLOW else BLOCK
        val lines = config.lines().toMutableList()
        var replaced = false

        val updated = lines.map { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("$DIRECTIVE ")) {
                replaced = true
                directive
            } else {
                line
            }
        }

        if (replaced) {
            return updated.joinToString("\n")
        }

        return updated.joinToString("\n").trimEnd('\n', ' ') + "\n" + directive + "\n"
    }

    /**
     * Читает политику IPv6 из конфигурации.
     *
     * @param config конфигурация профиля.
     * @return `true`, если IPv6 разрешён явно.
     */
    fun isAllowed(config: String): Boolean = config.lines().any { line ->
        val trimmed = line.trim()
        trimmed == ALLOW || trimmed.startsWith("$ALLOW ") ||
            trimmed.startsWith("$ALLOW\t")
    }
}
