#include "zae/ipc/config_policy.hpp"

#include <algorithm>
#include <sstream>

#include "zae/core/config_validator.hpp"

namespace zae::ipc {
namespace {

std::string trim(const std::string& value) {
    const auto begin = value.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) {
        return {};
    }
    const auto end = value.find_last_not_of(" \t\r\n");
    return value.substr(begin, end - begin + 1);
}

bool contains(const std::vector<std::string>& list, const std::string& value) {
    return std::find(list.begin(), list.end(), value) != list.end();
}

} // namespace

ConfigPolicy::ConfigPolicy(std::size_t maxConfigBytes) : maxConfigBytes_(maxConfigBytes) {}

const std::vector<std::string>& ConfigPolicy::forbiddenScriptDirectives() {
    // Директивы, запускающие внешние программы, подключающие плагины и
    // управляющие сетевым интерфейсом извне.
    static const std::vector<std::string> directives = {
        "up",
        "down",
        "up-delay",
        "route-up",
        "route-pre-down",
        "ipchange",
        "client-connect",
        "client-disconnect",
        "plugin",
        "tls-verify",
        "askpass",
        "engine",
        "providers",
        "script-security",
        "learn-address",
    };
    return directives;
}

const std::vector<std::string>& ConfigPolicy::forbiddenFileDirectives() {
    // Директивы, ссылающиеся на внешние файлы. Сертификаты и ключи
    // должны быть встроены в конфигурацию: иначе помощник читал бы
    // файлы, доступные привилегированному процессу.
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
        "crl-verify",
        "secret",
    };
    return directives;
}

ConfigPolicyResult ConfigPolicy::validate(const std::string& config) const {
    ConfigPolicyResult result;

    if (config.size() > maxConfigBytes_) {
        result.valid = false;
        result.code = ErrorCode::ConfigTooLarge;
        result.error = "Конфигурация превышает предельный размер: " + std::to_string(config.size()) +
                       " байт (предел " + std::to_string(maxConfigBytes_) + ")";
        return result;
    }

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

        if (contains(forbiddenScriptDirectives(), directive)) {
            result.valid = false;
            result.code = ErrorCode::ConfigRejected;
            result.rejectedDirective = directive;
            result.error = "Запрещённая директива «" + directive +
                           "»: запуск внешних программ, плагинов и управление интерфейсом "
                           "запрещены";
            return result;
        }

        if (contains(forbiddenFileDirectives(), directive)) {
            result.valid = false;
            result.code = ErrorCode::ConfigRejected;
            result.rejectedDirective = directive;
            result.error = "Запрещённая директива «" + directive +
                           "»: ссылка на внешний файл запрещена, содержимое нужно встроить "
                           "в конфигурацию";
            return result;
        }
    }

    // Общий allowlist директив: он общий с командой --check-config.
    const auto validation = zae::core::validateConfig(config);
    if (!validation.valid) {
        result.valid = false;
        result.code = ErrorCode::ConfigRejected;
        result.rejectedDirective = validation.rejectedDirective;
        result.error = validation.error.empty()
                           ? ("Недопустимая директива: " + validation.rejectedDirective)
                           : validation.error;
        return result;
    }

    result.valid = true;
    result.code = ErrorCode::None;
    return result;
}

} // namespace zae::ipc
