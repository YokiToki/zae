// Владелец системного DNS.
//
// Менеджер DNS отвечает за единственный глобальный слот DNS операционной
// системы: он помнит исходное состояние, применяет адреса туннеля и
// возвращает систему к исходному состоянию при завершении.
//
// Понятие владения повторяет поведение модуля native/core/mac_dns.cpp:
//   * Ours — ручные адреса записаны ZAE;
//   * Reset — ручные адреса отсутствуют (система сбросила конфигурацию);
//   * Foreign — ручные адреса записаны другим клиентом.
//
// Главное правило — «чужое не трогаем». Если слот DNS держит посторонний
// клиент, адреса туннеля не применяются, а восстановление не выполняется:
// чужую конфигурацию ZAE не переписывает. В обоих случаях результат
// содержит признак конфликта и понятное описание ситуации.

#pragma once

#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace zae::core {

/// Кто управляет слотом системного DNS.
enum class DnsOwnership {
    /// Состояние неизвестно (например, вне macOS).
    Unknown,
    /// Ручные адреса записаны ZAE.
    Ours,
    /// Ручные адреса отсутствуют: система сбросила конфигурацию.
    Reset,
    /// Ручные адреса записаны другим клиентом.
    Foreign,
};

/// Результат операции с DNS.
struct DnsOpResult {
    /// Признак успеха.
    bool ok = false;

    /// Признак того, что адреса применены системно.
    bool applied = false;

    /// Признак конфликта: слот DNS принадлежит постороннему клиенту.
    bool conflict = false;

    /// Состояние владения слотом после операции.
    DnsOwnership ownership = DnsOwnership::Unknown;

    /// Описание ошибки или ситуации (при ok == false либо при конфликте).
    std::string error;
};

/// Платформенный слой DNS.
///
/// Менеджер не знает, как устроена система: он решает, кто владеет слотом,
/// а изменения делегирует платформенному слою.
class DnsBackend {
  public:
    virtual ~DnsBackend() = default;

    /// Читает адреса DNS, настроенные в системе.
    virtual bool readServers(std::vector<std::string>* servers, std::string* error) = 0;

    /// Записывает адреса DNS в систему.
    ///
    /// Пустой список означает «убрать ручные адреса».
    virtual bool writeServers(const std::vector<std::string>& servers, std::string* error) = 0;

    /// Определяет, принадлежит ли слот DNS постороннему клиенту.
    ///
    /// Проверка только читает состояние: чужие настройки не изменяются.
    virtual bool foreignOwnerDetected(std::string* error) = 0;
};

/// Владелец системного DNS.
class DnsManager {
  public:
    /// Создаёт менеджер.
    ///
    /// Без платформенного слоя менеджер ведёт только учёт владения.
    explicit DnsManager(std::shared_ptr<DnsBackend> backend);
    ~DnsManager();

    DnsManager(const DnsManager&) = delete;
    DnsManager& operator=(const DnsManager&) = delete;

    /// Применяет адреса DNS сессии.
    ///
    /// Исходное состояние снимается при первом применении: именно к нему
    /// DNS возвращается при завершении сессии.
    ///
    /// Если слот DNS держит посторонний клиент, адреса не применяются:
    /// возвращается конфликт, чужая конфигурация остаётся нетронутой.
    bool apply(const std::string& sessionId,
               const std::vector<std::string>& servers,
               DnsOpResult* result);

    /// Снимает DNS сессии и возвращает исходное состояние.
    ///
    /// Если слот DNS забрал посторонний клиент, восстановление не
    /// выполняется: чужая конфигурация не трогается, результат содержит
    /// признак конфликта.
    bool release(const std::string& sessionId, DnsOpResult* result);

    /// Кто управляет слотом DNS.
    DnsOwnership ownership() const;

    /// Идентификатор сессии-владельца слота (пустая строка, если владельца нет).
    std::string owner() const;

    /// Исходные адреса DNS (снимок до первого изменения).
    std::vector<std::string> snapshotServers() const;

    /// Признак того, что снимок исходного состояния уже снят.
    bool hasSnapshot() const;

    /// Адреса DNS, которые система применяет сейчас.
    std::vector<std::string> currentServers() const;

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

/// Возвращает текстовое имя состояния владения.
const char* toString(DnsOwnership ownership);

/// Сравнивает списки адресов DNS без учёта порядка.
bool sameDnsServers(const std::vector<std::string>& left, const std::vector<std::string>& right);

} // namespace zae::core
