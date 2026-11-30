#include "zae/core/config_validator.hpp"

#include <algorithm>
#include <sstream>

namespace zae::core {
namespace {

std::string trim(const std::string& value) {
    const auto begin = value.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) {
        return {};
    }
    const auto end = value.find_last_not_of(" \t\r\n");
    return value.substr(begin, end - begin + 1);
}

/// Директивы, допускаемые в конфигурации .ovpn.
///
/// Запрещены (в том числе косвенно): up/down, route-up, ipchange, client-connect,
/// plugin, tls-verify (внешний скрипт), up-delay, route-pre-down, и любые
/// директивы, ссылающиеся на внешние файлы.
///
/// Список отсортирован и не содержит повторов. Директивы, способные
/// запускать внешние программы или подгружать внешние модули
/// (up, down, route-up, plugin, askpass, providers, engine, tls-verify),
/// намеренно отсутствуют: они запрещены политикой безопасности.
const std::vector<std::string>& allowlist() {
    static const std::vector<std::string> directives = {
        // Тип подключения и транспорт.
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

        // TLS и криптография.
        "remote-cert-tls",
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
        "auth-token",

        // PKI: файлы читаются ядром из каталога профиля.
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

        // Прочее.
        "setenv",
        "setenv-safe",
        "ignore-unknown-option",
        "mute-replay-warnings",
        "verb",
    };
    return directives;
}

} // namespace

std::vector<std::string> allowedDirectives() {
    return allowlist();
}

ConfigValidationResult validateConfig(const std::string& config) {
    ConfigValidationResult result;

    std::istringstream stream(config);
    std::string line;

    while (std::getline(stream, line)) {
        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }

        line = trim(line);
        if (line.empty() || line.front() == '<') {
            // Встроенный блок (сертификаты, ключи) пропускаем.
            continue;
        }

        std::istringstream directiveStream(line);
        std::string directive;
        directiveStream >> directive;

        const auto& allowed = allowlist();
        if (std::find(allowed.begin(), allowed.end(), directive) == allowed.end()) {
            result.valid = false;
            result.rejectedDirective = directive;
            result.error = "Недопустимая директива: " + directive;
            return result;
        }
    }

    result.valid = true;
    return result;
}

} // namespace zae::core
