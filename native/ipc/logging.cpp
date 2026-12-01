#include "zae/ipc/logging.hpp"

#include <chrono>
#include <ctime>
#include <fstream>
#include <iostream>

namespace zae::ipc {
namespace {

/// Возвращает текущее время в формате ISO 8601 (UTC).
std::string timestamp() {
    const auto now = std::chrono::system_clock::now();
    const auto seconds = std::chrono::system_clock::to_time_t(now);
    const auto milliseconds = std::chrono::duration_cast<std::chrono::milliseconds>(
                                  now.time_since_epoch()) %
                              1000;

    std::tm parts {};
    ::gmtime_r(&seconds, &parts);

    char buffer[64];
    std::snprintf(buffer, sizeof(buffer), "%04d-%02d-%02dT%02d:%02d:%02d.%03dZ",
                  parts.tm_year + 1900, parts.tm_mon + 1, parts.tm_mday, parts.tm_hour,
                  parts.tm_min, parts.tm_sec, static_cast<int>(milliseconds.count()));
    return std::string(buffer);
}

/// Экранирует значение так, чтобы одна запись журнала осталась одной строкей.
std::string sanitize(const std::string& value) {
    std::string result;
    result.reserve(value.size());
    for (const char symbol : value) {
        if (symbol == '\n' || symbol == '\r') {
            result += ' ';
        } else {
            result += symbol;
        }
    }
    return result;
}

} // namespace

Logger::Logger(std::string path) : path_(std::move(path)) {}

void Logger::setPath(std::string path) {
    std::lock_guard<std::mutex> lock(mutex_);
    path_ = std::move(path);
}

void Logger::setRedactor(std::shared_ptr<SecretRedactor> redactor) {
    std::lock_guard<std::mutex> lock(mutex_);
    redactor_ = std::move(redactor);
}

void Logger::write(const std::string& level, const std::string& message) {
    std::lock_guard<std::mutex> lock(mutex_);

    std::string text = message;
    if (redactor_) {
        text = redactor_->redact(text);
    }
    text = sanitize(text);

    const auto line = timestamp() + " " + level + " " + text + "\n";

    if (path_.empty()) {
        std::cerr << line;
        std::cerr.flush();
        return;
    }

    std::ofstream file(path_, std::ios::app);
    if (!file) {
        // Журнал недоступен: это не повод ронять помощника, но событие
        // должно быть заметно в стандартном потоке ошибок.
        std::cerr << line;
        std::cerr.flush();
        return;
    }
    file << line;
}

void Logger::info(const std::string& message) {
    write("INFO", message);
}

void Logger::warn(const std::string& message) {
    write("WARN", message);
}

void Logger::error(const std::string& message) {
    write("ERROR", message);
}

AuditLog::AuditLog(std::string path) : path_(std::move(path)) {}

void AuditLog::setPath(std::string path) {
    std::lock_guard<std::mutex> lock(mutex_);
    path_ = std::move(path);
}

void AuditLog::setRedactor(std::shared_ptr<SecretRedactor> redactor) {
    std::lock_guard<std::mutex> lock(mutex_);
    redactor_ = std::move(redactor);
}

void AuditLog::record(const std::string& operation, const std::string& result,
                       const std::string& detail, uid_t uid) {
    std::lock_guard<std::mutex> lock(mutex_);

    if (path_.empty()) {
        return;
    }

    std::string safeDetail = detail;
    if (redactor_) {
        safeDetail = redactor_->redact(safeDetail);
    }
    safeDetail = sanitize(safeDetail);

    std::string line = timestamp();
    line += " uid=" + std::to_string(static_cast<unsigned long long>(uid));
    line += " op=" + operation;
    line += " result=" + result;
    if (!safeDetail.empty()) {
        line += " detail=\"" + safeDetail + "\"";
    }
    line += "\n";

    std::ofstream file(path_, std::ios::app);
    if (!file) {
        return;
    }
    file << line;
}

} // namespace zae::ipc
