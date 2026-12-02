#include "zae/core/config_validator.hpp"

#include <algorithm>
#include <cstdint>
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

/// Разбирает адрес IPv4 в сетевом порядке.
///
/// Возвращает false, если адрес не является корректным IPv4-адресом.
bool parseIpv4(const std::string& text, std::uint32_t& result) {
    std::uint32_t value = 0;
    int octet = 0;
    std::size_t digits = 0;

    for (const char c : text) {
        if (c == '.') {
            if (digits == 0 || octet > 255) {
                return false;
            }
            value = (value << 8) | static_cast<std::uint32_t>(octet);
            octet = 0;
            digits = 0;
            continue;
        }
        if (c < '0' || c > '9') {
            return false;
        }
        if (++digits > 3) {
            return false;
        }
        octet = octet * 10 + (c - '0');
    }

    if (digits == 0 || octet > 255) {
        return false;
    }
    value = (value << 8) | static_cast<std::uint32_t>(octet);
    result = value;
    return true;
}

/// Разбирает маску подсети в длину префикса.
///
/// Принимает как точечную маску (`255.255.255.0`), так и длину префикса
/// (`24`).
bool parsePrefixLength(const std::string& text, int& prefixLength) {
    if (text.empty()) {
        return false;
    }

    if (text.find('.') != std::string::npos) {
        std::uint32_t mask = 0;
        if (!parseIpv4(text, mask)) {
            return false;
        }

        // Маска должна состоять из единиц, за которыми идут нули.
        int length = 0;
        bool sawZero = false;
        for (int bit = 31; bit >= 0; --bit) {
            if ((mask >> bit) & 1U) {
                if (sawZero) {
                    return false;
                }
                ++length;
            } else {
                sawZero = true;
            }
        }
        prefixLength = length;
        return true;
    }

    try {
        const int value = std::stoi(text);
        if (value < 0 || value > 32) {
            return false;
        }
        prefixLength = value;
        return true;
    } catch (const std::exception&) {
        return false;
    }
}

/// Обнуляет host-часть адреса по длине префикса.
std::uint32_t applyMask(std::uint32_t address, int prefixLength) {
    if (prefixLength == 0) {
        return 0;
    }
    if (prefixLength >= 32) {
        return address;
    }
    const std::uint32_t mask = 0xFFFFFFFFU << (32 - prefixLength);
    return address & mask;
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
        "auth-token",

        // PKI: сертификаты и ключи принимаются только во встроенных
        // блоках (<ca>…</ca> и подобных). Ссылка на внешний файл
        // отвергается: файл лежит вне приватного каталога профиля, и его
        // содержимое приложение не контролирует. Список совпадает с
        // запрещёнными файловыми директивами помощника
        // (`native/ipc/config_policy.cpp`), иначе конфигурация,
        // принятая приложением, отклонялась бы помощником.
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

        // Блокировка протоколов.
        //
        // Директивы понимает ядро OpenVPN 3: `block-ipv6` запрещает ядру
        // настраивать IPv6 в тун-интерфейсе и направлять в него маршрут
        // по умолчанию. `zae-ipv6` — собственная директива ZAE: она задаёт
        // явное разрешение пользователя на IPv6 и удаляется из
        // конфигурации перед передачей ядру.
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
    };
    return directives;
}

} // namespace

bool Subnet::overlaps(const Subnet& other) const {
    const int length = std::min(prefixLength, other.prefixLength);
    const std::uint32_t mask = length == 0 ? 0U : (0xFFFFFFFFU << (32 - length));
    return (applyMask(address, length) & mask) == (applyMask(other.address, length) & mask);
}

std::string Subnet::toString() const {
    const std::uint32_t value = applyMask(address, prefixLength);
    return std::to_string((value >> 24) & 0xFF) + "." +
           std::to_string((value >> 16) & 0xFF) + "." +
           std::to_string((value >> 8) & 0xFF) + "." +
           std::to_string(value & 0xFF) + "/" + std::to_string(prefixLength);
}

bool parseSubnet(const std::string& text, Subnet* subnet) {
    if (!subnet) {
        return false;
    }

    const auto slash = text.find('/');
    if (slash == std::string::npos) {
        return false;
    }

    std::uint32_t address = 0;
    if (!parseIpv4(text.substr(0, slash), address)) {
        return false;
    }

    int length = 0;
    if (!parsePrefixLength(text.substr(slash + 1), length)) {
        return false;
    }

    subnet->address = applyMask(address, length);
    subnet->prefixLength = length;
    return true;
}

RoutePlan analyzeRoutes(const std::string& config) {
    RoutePlan plan;

    std::istringstream stream(config);
    std::string line;

    bool insideInlineBlock = false;

    while (std::getline(stream, line)) {
        const auto trimmed = trim(line);

        if (insideInlineBlock) {
            if (trimmed.rfind("</", 0) == 0) {
                insideInlineBlock = false;
            }
            continue;
        }

        if (!trimmed.empty() && trimmed.front() == '<') {
            if (trimmed.find("</") == std::string::npos) {
                insideInlineBlock = true;
            }
            continue;
        }

        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }
        line = trim(line);
        if (line.empty()) {
            continue;
        }

        std::istringstream directiveStream(line);
        std::string directive;
        directiveStream >> directive;

        if (directive == "redirect-gateway") {
            // Любая форма redirect-gateway забирает трафик по умолчанию.
            plan.fullTunnel = true;
            continue;
        }

        if (directive == "route") {
            std::string addressText;
            std::string maskText;
            directiveStream >> addressText >> maskText;

            std::uint32_t address = 0;
            int prefixLength = 0;
            if (!parseIpv4(addressText, address) || !parsePrefixLength(maskText, prefixLength)) {
                continue;
            }

            plan.subnets.push_back({applyMask(address, prefixLength), prefixLength});
            continue;
        }

        if (directive == "route-ipv6") {
            // IPv6-маршруты хранятся текстом: адрес IPv6 не помещается в
            // 32-битную структуру Subnet.
            std::string addressText;
            std::string prefixText;
            directiveStream >> addressText >> prefixText;

            if (addressText.empty() || prefixText.empty()) {
                continue;
            }

            plan.ipv6Routes.push_back(addressText + "/" + prefixText);
            plan.ipv6Requested = true;
            continue;
        }

        if (directive == "ifconfig-ipv6") {
            // Адрес IPv6 туннеля: без него туннель не может нести IPv6.
            plan.ipv6Requested = true;
            continue;
        }
    }

    return plan;
}

Ipv6Intent parseIpv6Intent(const std::string& config) {
    Ipv6Intent intent;

    std::istringstream stream(config);
    std::string line;

    bool insideInlineBlock = false;

    while (std::getline(stream, line)) {
        const auto trimmed = trim(line);

        if (insideInlineBlock) {
            if (trimmed.rfind("</", 0) == 0) {
                insideInlineBlock = false;
            }
            continue;
        }

        if (!trimmed.empty() && trimmed.front() == '<') {
            if (trimmed.find("</") == std::string::npos) {
                insideInlineBlock = true;
            }
            continue;
        }

        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }
        line = trim(line);
        if (line.empty()) {
            continue;
        }

        std::istringstream directiveStream(line);
        std::string directive;
        directiveStream >> directive;

        if (directive == "block-ipv6") {
            intent.blockRequested = true;
            continue;
        }

        if (directive == "zae-ipv6") {
            std::string value;
            directiveStream >> value;
            if (value == "allow") {
                intent.optIn = true;
            } else if (value == "block") {
                intent.optIn = false;
            }
            continue;
        }
    }

    return intent;
}

std::vector<std::string> allowedDirectives() {
    return allowlist();
}

/// Есть ли в конфигурации директива контроля простоя соединения.
///
/// Такие директивы взаимно исключают друг друга, поэтому значение по
/// умолчанию добавляется только когда их нет вовсе.
bool hasKeepalivePolicy(const std::string& config) {
    std::istringstream stream(config);
    std::string line;

    bool insideInlineBlock = false;

    while (std::getline(stream, line)) {
        const auto trimmed = trim(line);

        if (insideInlineBlock) {
            if (trimmed.rfind("</", 0) == 0) {
                insideInlineBlock = false;
            }
            continue;
        }

        if (!trimmed.empty() && trimmed.front() == '<') {
            if (trimmed.find("</") == std::string::npos) {
                insideInlineBlock = true;
            }
            continue;
        }

        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }
        line = trim(line);
        if (line.empty()) {
            continue;
        }

        std::istringstream directiveStream(line);
        std::string directive;
        directiveStream >> directive;

        if (directive == "ping-restart" || directive == "ping-exit" ||
            directive == "keepalive" || directive == "infinite") {
            return true;
        }
    }

    return false;
}

std::string normalizeConfig(const std::string& config) {
    std::istringstream stream(config);
    std::string line;
    std::string result;

    bool insideInlineBlock = false;

    while (std::getline(stream, line)) {
        const auto trimmed = trim(line);

        if (insideInlineBlock) {
            if (trimmed.rfind("</", 0) == 0) {
                insideInlineBlock = false;
            }
            result += line;
            result += '\n';
            continue;
        }

        if (!trimmed.empty() && trimmed.front() == '<') {
            if (trimmed.find("</") == std::string::npos) {
                insideInlineBlock = true;
            }
            result += line;
            result += '\n';
            continue;
        }

        // Разбираем директиву, сохраняя её исходное написание.
        std::istringstream directiveStream(trimmed);
        std::string directive;
        directiveStream >> directive;

        if (directive == "zae-ipv6") {
            // Собственная директива ZAE: ядро OpenVPN её не понимает, а
            // неизвестная директива в конфигурации приводит к ошибке
            // запуска («unused options»). Намерение по IPv6 уже разобрано
            // (parseIpv6Intent), поэтому директива просто удаляется.
            continue;
        }

        if (directive == "ns-cert-type") {
            std::string argument;
            directiveStream >> argument;

            if (argument == "server") {
                // Эквивалентная замена: проверка сертификата сервера
                // на соответствие роли TLS-сервера.
                result += "remote-cert-tls server\n";
                continue;
            }
            if (argument == "client") {
                // Для клиента директива не проверяет ничего: она означала
                // «мой сертификат выдан с ролью клиента», что в нашем
                // сценарии не проверяется.
                continue;
            }
        }

        result += line;
        result += '\n';
    }

    if (!hasKeepalivePolicy(config)) {
        // Без контроля простоя соединение с пропавшим сервером считается
        // живым: UDP не сообщает об обрыве, и туннель остаётся поднятым
        // молча. Тогда и kill switch не включается — трафик уходит в
        // туннель, из которого ничего не приходит. Значение по умолчанию
        // даёт ядру заметить обрыв и сообщить о нём.
        result = "ping-restart 15\n" + result;
    }

    return result;
}

/// Директивы, допустимые только во встроенных блоках.
///
/// Такая директива отдельной строкой ссылается на внешний файл, а он
/// лежит вне приватного каталога профиля. Поэтому форма с файлом
/// отвергается, а встроенный блок (<ca>…</ca>) разбирается как данные.
const std::vector<std::string>& inlineOnlyDirectives() {
    static const std::vector<std::string> directives = {
        "ca",
        "cert",
        "key",
        "dh",
        "pkcs12",
        "extra-certs",
        "tls-auth",
        "tls-crypt",
        "tls-crypt-v2",
    };
    return directives;
}

ConfigValidationResult validateConfig(const std::string& config) {
    ConfigValidationResult result;

    std::istringstream stream(config);
    std::string line;

    // Встроенные блоки (<ca>, <cert>, <key>, …) пропускаются целиком:
    // их содержимое — данные, а не директивы.
    bool insideInlineBlock = false;

    while (std::getline(stream, line)) {
        const auto trimmed = trim(line);

        if (insideInlineBlock) {
            if (trimmed.rfind("</", 0) == 0) {
                insideInlineBlock = false;
            }
            continue;
        }

        if (!trimmed.empty() && trimmed.front() == '<') {
            if (trimmed.find("</") == std::string::npos) {
                // Открывающий тег встроенного блока: пропускаем содержимое
                // до закрывающего тега.
                insideInlineBlock = true;
            }
            continue;
        }

        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }

        line = trim(line);
        if (line.empty()) {
            continue;
        }

        std::istringstream directiveStream(line);
        std::string directive;
        directiveStream >> directive;

        const auto& inlineOnly = inlineOnlyDirectives();
        if (std::find(inlineOnly.begin(), inlineOnly.end(), directive) != inlineOnly.end()) {
            result.valid = false;
            result.rejectedDirective = directive;
            result.error = "Директива " + directive +
                           " не может ссылаться на внешний файл: содержимое должно быть "
                           "встроено в конфигурацию";
            return result;
        }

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
