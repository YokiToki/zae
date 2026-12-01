// Журнал помощника и отдельный аудит-журнал привилегированных операций.
//
// Оба журнала применяют редакцию секретов: пароль, ответ на challenge
// и содержимое приватного ключа не должны попасть в файлы журналов.

#pragma once

#include <sys/types.h>

#include <memory>
#include <mutex>
#include <string>

#include "zae/ipc/redaction.hpp"

namespace zae::ipc {

/// Обычный журнал помощника.
class Logger {
  public:
    /// Создаёт журнал. Пустой путь означает вывод в стандартный поток ошибок.
    explicit Logger(std::string path = {});

    /// Задаёт путь файла журнала.
    void setPath(std::string path);

    /// Возвращает путь файла журнала.
    const std::string& path() const { return path_; }

    /// Подключает редактор секретов.
    void setRedactor(std::shared_ptr<SecretRedactor> redactor);

    /// Записывает строку в журнал.
    void write(const std::string& level, const std::string& message);

    /// Записывает строку с уровнем INFO.
    void info(const std::string& message);

    /// Записывает строку с уровнем WARN.
    void warn(const std::string& message);

    /// Записывает строку с уровнем ERROR.
    void error(const std::string& message);

  private:
    mutable std::mutex mutex_;
    std::string path_;
    std::shared_ptr<SecretRedactor> redactor_;
};

/// Аудит-журнал привилегированных операций.
///
/// Отдельный от обычного журнала файл: в нём фиксируются время, тип
/// операции, результат и, при отказе, причина. Секреты в записи
/// отсутствуют.
class AuditLog {
  public:
    /// Создаёт аудит-журнал. Пустой путь отключает запись.
    explicit AuditLog(std::string path = {});

    /// Задаёт путь файла аудит-журнала.
    void setPath(std::string path);

    /// Возвращает путь файла аудит-журнала.
    const std::string& path() const { return path_; }

    /// Подключает редактор секретов.
    void setRedactor(std::shared_ptr<SecretRedactor> redactor);

    /// Фиксирует привилегированную операцию.
    ///
    /// operation — тип операции («connect», «disconnect», …),
    /// result — результат («success», «rejected», «failed»),
    /// detail — дополнительные сведения без секретов.
    void record(const std::string& operation, const std::string& result, const std::string& detail,
                uid_t uid = 0);

  private:
    mutable std::mutex mutex_;
    std::string path_;
    std::shared_ptr<SecretRedactor> redactor_;
};

} // namespace zae::ipc
