// Проверка конфигурации, передаваемой через IPC.
//
// Правила проверки (см. native/docs/ipc-protocol.md):
//   * размер конфигурации ограничен;
//   * директивы выбираются из allowlist;
//   * запрещены директивы запуска внешних программ, подключения
//     плагинов и управления интерфейсом;
//   * запрещены ссылки на внешние файлы: сертификаты и ключи должны быть
//     встроены в конфигурацию.

#pragma once

#include <cstddef>
#include <string>
#include <vector>

#include "zae/ipc/protocol.hpp"

namespace zae::ipc {

/// Результат проверки конфигурации.
struct ConfigPolicyResult {
    /// Признак того, что конфигурация принята.
    bool valid = false;

    /// Код ошибки протокола, которым отвечает помощник.
    ErrorCode code = ErrorCode::None;

    /// Описание причины отказа.
    std::string error;

    /// Имя запрещённой директивы (пусто, если причина в размере).
    std::string rejectedDirective;
};

/// Проверка конфигурации по правилам IPC-протокола.
class ConfigPolicy {
  public:
    /// Создаёт проверку с предельным размером конфигурации.
    explicit ConfigPolicy(std::size_t maxConfigBytes = kMaxConfigBytes);

    /// Проверяет конфигурацию.
    ConfigPolicyResult validate(const std::string& config) const;

    /// Возвращает список запрещённых директив запуска внешних программ.
    static const std::vector<std::string>& forbiddenScriptDirectives();

    /// Возвращает список директив, ссылающихся на внешние файлы.
    static const std::vector<std::string>& forbiddenFileDirectives();

  private:
    std::size_t maxConfigBytes_;
};

} // namespace zae::ipc
