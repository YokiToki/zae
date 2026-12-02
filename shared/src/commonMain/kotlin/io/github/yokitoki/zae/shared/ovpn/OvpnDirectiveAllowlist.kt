package io.github.yokitoki.zae.shared.ovpn

/**
 * Allowlist директив конфигурации OpenVPN.
 *
 * Список разрешённых директив повторяет политику нативного слоя
 * (`native/core/config_validator.cpp`): клиентская проверка отсекает
 * недопустимые директивы раньше, чем конфигурация дойдёт до ядра.
 *
 * Директивы, исполняющие код или читающие файлы извне, запрещены:
 * - `up`, `down`, `route-up`, `plugin`, `askpass`, `providers`, `engine`,
 *   `tls-verify` выполняют внешние действия либо читают файлы;
 * - `script-security` разрешает запуск скриптов;
 * - `auth-token` содержит токен аутентификации, который не должен попадать
 *   в метаданные профиля.
 */
object OvpnDirectiveAllowlist {

    /** Директивы, которые запрещены политикой безопасности. */
    val forbidden: Set<String> = setOf(
        "up",
        "down",
        "route-up",
        "ipchange",
        "client-connect",
        "client-disconnect",
        "learn-address",
        "auth-user-pass-verify",
        "tls-verify",
        "plugin",
        "askpass",
        "providers",
        "engine",
        "script-security",
        "management",
        "management-client",
        "management-external-cert",
        "management-external-key",
        "management-signal",
        "management-query-passwords",
        "management-hold",
        "management-up-down",
        "syslog",
        "log",
        "writepid",
        "chroot",
        "user",
        "group",
        "daemon",
        "ifconfig-noexec-not-used",
        "setenv-safe-not-used",
        "auth-token",
    )

    /**
     * Директивы PKI, которым запрещено указывать внешний файл.
     *
     * Сертификаты и ключи должны быть встроены в конфигурацию. Форма с
     * путём к файлу отвергается: файл лежит вне приватного каталога
     * профиля, и его содержимое приложение не контролирует.
     *
     * Список совпадает с запрещёнными файловыми директивами привилегированного
     * помощника (`native/ipc/config_policy.cpp`): иначе конфигурация,
     * принятая приложением, отклонялась бы помощником на границе доверия.
     */
    val fileReferenceOnly: Set<String> = setOf(
        "ca",
        "cert",
        "key",
        "dh",
        "pkcs12",
        "extra-certs",
        "tls-auth",
        "tls-crypt",
        "tls-crypt-v2",
    )

    /** Разрешённые директивы. */
    val allowed: Set<String> = setOf(
        // Имя профиля и тип подключения.
        "name",
        "client",
        "dev",
        "dev-type",
        "proto",
        "remote",
        "remote-random",
        "remote-random-hostname",
        "resolv-retry",
        "nobind",
        "float",
        "socks-proxy",
        "http-proxy",

        // Сохранение состояния и таймауты.
        "persist-key",
        "persist-tun",
        "auth-nocache",
        "reneg-sec",
        "hand-window",
        "tran-window",
        "connect-retry",
        "connect-timeout",
        "ping-restart",
        "ping-exit",
        "keepalive",
        "infinite",

        // TLS и криптография.
        "remote-cert-tls",
        "ns-cert-type",
        "remote-cert-ku",
        "verify-x509-name",
        "verify-hash",
        "tls-client",
        "tls-version-min",
        "tls-cipher",
        "tls-cert-profile",
        "tls-remote",
        "tls-auth",
        "tls-crypt",
        "tls-crypt-v2",
        "tls-export-cert",
        "key-direction",
        "ecdh-curve",
        "cipher",
        "auth",
        "data-ciphers",
        "data-ciphers-fallback",
        "explicit-exit-notify",

        // Сжатие.
        "comp-lzo",
        "compress",

        // Аутентификация.
        "auth-user-pass",
        "username",
        "static-challenge",

        // PKI: только встроенные сертификаты.
        "ca",
        "cert",
        "key",
        "dh",
        "pkcs12",
        "extra-certs",

        // Сеть и маршрутизация.
        "ifconfig",
        "ifconfig-ipv6",
        "ifconfig-noexec",
        "route",
        "route-ipv6",
        "route-gateway",
        "route-metric",
        "route-noexec",
        "max-routes",
        "redirect-gateway",
        "redirect-private",
        "pull",
        "push",
        "topology",
        "tun-mtu",
        "tun-mtu-extra",
        "mssfix",
        "fragment",

        // Сетевые гарантии.
        //
        // `zae-ipv6` — собственная директива ZAE: ею пользователь включает
        // IPv6 для раздельного туннеля. Нативный слой разбирает её и
        // удаляет перед передачей конфигурации ядру, поэтому само ядро её
        // не видит. Остальные три директивы понимает ядро OpenVPN.
        "block-ipv4",
        "block-ipv6",
        "block-outside-dns",
        "zae-ipv6",

        // Прочее.
        "setenv",
        "setenv-safe",
        "ignore-unknown-option",
        "mute-replay-warnings",
        "verb",
    )

    /** Предельный размер файла конфигурации, байт. */
    const val MAX_FILE_SIZE_BYTES: Int = 256 * 1024

    /** Предельное число директив в конфигурации. */
    const val MAX_DIRECTIVES: Int = 500

    /**
     * Проверяет директиву.
     *
     * @param name имя директивы.
     * @param arguments аргументы директивы.
     * @return `null`, если директива допустима, иначе описание отказа.
     */
    fun rejectReason(name: String, arguments: List<String>): String? = when {
        name in forbidden ->
            "Недопустимая директива: $name"

        name in fileReferenceOnly && arguments.isNotEmpty() ->
            "Директива $name не может ссылаться на внешний файл: " +
                "сертификаты и ключи должны быть встроены в конфигурацию"

        name !in allowed ->
            "Неизвестная директива: $name"

        else -> null
    }
}
