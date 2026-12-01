#include "zae/ipc/redaction.hpp"

#include <algorithm>
#include <sstream>

namespace zae::ipc {
namespace {

/// Минимальная длина секрета, при которой его разумно искать в тексте.
///
/// Короткие значения (вроде кода «1») встречаются в тексте слишком
/// часто: их замена испортила бы журнал, не защищая ничего.
constexpr std::size_t kMinSecretLength = 4;

std::string trim(const std::string& value) {
    const auto begin = value.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) {
        return {};
    }
    const auto end = value.find_last_not_of(" \t\r\n");
    return value.substr(begin, end - begin + 1);
}

/// Возвращает содержимое встроенного блока с указанным именем.
bool extractInlineBlock(const std::string& config, const std::string& tag,
                        std::vector<std::string>& result) {
    const std::string open = "<" + tag + ">";
    const std::string close = "</" + tag + ">";

    std::size_t position = 0;
    while ((position = config.find(open, position)) != std::string::npos) {
        const auto contentStart = position + open.size();
        const auto contentEnd = config.find(close, contentStart);
        if (contentEnd == std::string::npos) {
            return false;
        }
        result.push_back(config.substr(contentStart, contentEnd - contentStart));
        position = contentEnd + close.size();
    }
    return true;
}

} // namespace

void SecretRedactor::addSecret(const std::string& secret) {
    if (secret.size() < kMinSecretLength) {
        return;
    }
    std::lock_guard<std::mutex> lock(mutex_);
    if (std::find(secrets_.begin(), secrets_.end(), secret) != secrets_.end()) {
        return;
    }
    secrets_.push_back(secret);
}

std::string SecretRedactor::redact(const std::string& text) const {
    std::lock_guard<std::mutex> lock(mutex_);

    std::string result = text;
    for (const auto& secret : secrets_) {
        std::size_t position = 0;
        while ((position = result.find(secret, position)) != std::string::npos) {
            result.replace(position, secret.size(), kRedactedPlaceholder);
            position += std::string(kRedactedPlaceholder).size();
        }
    }
    return result;
}

std::vector<std::string> SecretRedactor::extractConfigSecrets(const std::string& config) {
    std::vector<std::string> result;

    for (const auto& tag : {"key", "tls-auth", "tls-crypt"}) {
        if (!extractInlineBlock(config, tag, result)) {
            // Блок не закрыт: содержимое считать секретом целиком нельзя.
            // Конфигурация с незакрытым блоком отклоняется проверкой
            // безопасности, поэтому здесь ничего не добавляем.
            continue;
        }
    }

    std::vector<std::string> trimmed;
    for (auto& value : result) {
        auto item = trim(value);
        if (!item.empty()) {
            trimmed.push_back(std::move(item));
        }
    }
    return trimmed;
}

std::size_t SecretRedactor::secretCount() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return secrets_.size();
}

} // namespace zae::ipc
