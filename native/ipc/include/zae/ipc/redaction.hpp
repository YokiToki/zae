// Редакция секретов в журналах и аудит-журнале.
//
// Секреты (пароль, ответ на challenge, содержимое приватного ключа)
// не должны попадать ни в обычный журнал, ни в аудит-журнал, ни в
// ответы IPC. Здесь собирается набор известных секретов, а текст,
// попадающий в журнал, очищается от их вхождений.

#pragma once

#include <mutex>
#include <string>
#include <vector>

namespace zae::ipc {

/// Замена секрета в тексте журнала.
inline constexpr const char* kRedactedPlaceholder = "***REDACTED***";

/// Набор известных секретов и очистка текста от них.
class SecretRedactor {
  public:
    /// Регистрирует секрет. Пустые и слишком короткие значения
    /// игнорируются: иначе в журнале появлялись бы бессмысленные
    /// замены вроде «***REDACTED***» вместо каждого символа.
    void addSecret(const std::string& secret);

    /// Заменяет все известные секреты в тексте на заглушку.
    std::string redact(const std::string& text) const;

    /// Извлекает секретные фрагменты конфигурации.
    ///
    /// Возвращает содержимое встроенных блоков <key>, <tls-auth> и
    /// <tls-crypt>: это ключевой материал, который не должен
    /// попадать в журнал.
    static std::vector<std::string> extractConfigSecrets(const std::string& config);

    /// Возвращает число зарегистрированных секретов.
    std::size_t secretCount() const;

  private:
    mutable std::mutex mutex_;
    std::vector<std::string> secrets_;
};

} // namespace zae::ipc
