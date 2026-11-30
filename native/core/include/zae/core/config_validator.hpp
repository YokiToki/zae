// Проверка конфигураций .ovpn.
//
// Проверка по списку разрешённых директив выполняется ДО передачи
// конфигурации в привилегированный помощник, чтобы запрещённые директивы
// (запуск внешних программ, плагины, внешние файлы) не доходили до ядра.

#pragma once

#include <string>
#include <vector>

namespace zae::core {

/// Результат проверки конфигурации.
struct ConfigValidationResult {
    bool valid = false;
    std::string error;
    std::string rejectedDirective;
};

/// Проверяет конфигурацию по allowlist директив.
ConfigValidationResult validateConfig(const std::string& config);

/// Возвращает список разрешённых директив.
std::vector<std::string> allowedDirectives();

} // namespace zae::core
