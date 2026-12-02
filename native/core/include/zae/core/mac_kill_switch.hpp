// Kill switch и блокировка IPv6 на macOS (правила pf).
//
// Модуль применяет к системе решения, принятые чистой логикой
// (zae/core/network_safety.hpp): собирает текст правил pf и загружает их
// в собственный якорь ZAE.
//
// Требования к якорю:
//
//   * якорь должен быть объявлен в /etc/pf.conf (установщик помощника
//     native/scripts/install-helper.sh добавляет строку `anchor "zae"`);
//   * якорь объявляется последним правилом pf.conf, чтобы решения ZAE
//     применялись после правил системы: в pf действует последнее
//     подошедшее правило.
//
// Правила pf снимаются при отключении сессии, при восстановлении туннеля и
// при остановке помощника. После аварийного завершения помощника состояние
// сохраняется в файле, и новый экземпляр восстанавливает блокировку
// (см. restoreFromStateFile): блокировка держится до явного отключения
// пользователем.
//
// Модуль не требует прав root сам по себе: права нужны процессу, который
// вызывает pfctl. Проверка состояния выполняется без обращения к системе —
// через подставной backend, поэтому логика проверяется обычным тестом.

#pragma once

#include <cstdint>
#include <memory>
#include <string>

#include "zae/core/network_safety.hpp"

namespace zae::core {
namespace macpf {

/// Применение правил pf.
///
/// Интерфейс выделен отдельно, чтобы логику можно было проверять без
/// прав root: тест подставляет реализацию, которая только запоминает
/// вызовы.
class PfBackend {
  public:
    virtual ~PfBackend() = default;

    /// Загружает правила в якорь.
    ///
    /// Возвращает false, если загрузить не удалось; в error записывается
    /// описание причины.
    virtual bool applyRules(const std::string& anchor, const std::string& rules,
                             std::string* error) = 0;

    /// Удаляет правила якоря.
    virtual bool clearRules(const std::string& anchor, std::string* error) = 0;

    /// Доступен ли механизм pf в системе.
    virtual bool available(std::string* error) const = 0;

    /// Проверяет, что якорь объявлен в основном наборе правил pf.
    ///
    /// Правила якоря не действуют, пока на якорь не ссылается ни одно
    /// правило /etc/pf.conf. Штатная реализация дописывает ссылку и
    /// перечитывает набор правил; подставные реализации ничего не
    /// меняют.
    virtual bool ensureAnchor(const std::string& anchor, std::string* error) {
        (void)anchor;
        if (error) {
            error->clear();
        }
        return true;
    }
};

/// Backend, вызывающий системный pfctl.
class PfctlBackend : public PfBackend {
  public:
    explicit PfctlBackend(std::string pfctlPath = "/sbin/pfctl",
                          std::string pfConfPath = "/etc/pf.conf");

    bool applyRules(const std::string& anchor, const std::string& rules,
                    std::string* error) override;
    bool clearRules(const std::string& anchor, std::string* error) override;
    bool available(std::string* error) const override;
    bool ensureAnchor(const std::string& anchor, std::string* error) override;

  private:
    std::string pfctlPath_;
    std::string pfConfPath_;
};

/// Состояние kill switch.
struct KillSwitchState {
    /// Есть ли сессия, ради которой защита включена.
    bool armed = false;

    /// Включена ли блокировка прямо сейчас.
    bool engaged = false;

    /// Блокируется ли исходящий IPv6-трафик.
    bool ipv6Blocked = false;

    /// Состояние туннеля.
    safety::TunnelHealth tunnel = safety::TunnelHealth::Down;

    /// Идентификатор сессии.
    std::string sessionId;

    /// Адрес сервера VPN.
    std::string endpointHost;

    /// Порт сервера VPN.
    std::uint16_t endpointPort = 0;

    /// Пояснение последнего решения.
    std::string reason;
};

/// Контроллер kill switch.
///
/// Решения принимает чистая логика, а контроллер переводит их в правила pf
/// и хранит состояние в файле, чтобы блокировка пережила аварийное
/// завершение помощника.
class KillSwitch {
  public:
    /// @param backend применение правил pf.
    /// @param anchor имя якоря pf.
    /// @param statePath путь к файлу состояния.
    KillSwitch(std::shared_ptr<PfBackend> backend, std::string anchor = "zae",
               std::string statePath = "/var/run/zae/killswitch-state");

    ~KillSwitch();

    /// Включает защиту для сессии.
    ///
    /// @param sessionId идентификатор сессии.
    /// @param endpointHost адрес сервера VPN (IP-адрес).
    /// @param endpointPort порт сервера VPN.
    void arm(const std::string& sessionId, const std::string& endpointHost,
             std::uint16_t endpointPort);

    /// Сообщает состояние туннеля.
    ///
    /// Переход в Lost включает блокировку, переход в Up снимает её.
    void setTunnelHealth(safety::TunnelHealth health, const std::string& reason);

    /// Включает или выключает блокировку исходящего IPv6.
    ///
    /// Блокировка IPv6 нужна всё время, пока сессия активна: иначе
    /// IPv6-трафик ушёл бы в обход туннеля.
    void setIpv6Blocked(bool blocked);

    /// Снимает защиту: сессия завершена или пользователь отключился.
    void reset(const std::string& reason);

    /// Применяет текущее решение к системе.
    ///
    /// Возвращает false, если правила применить не удалось.
    bool apply(std::string* error = nullptr);

    /// Восстанавливает состояние после аварийного завершения помощника.
    ///
    /// Если в момент аварии блокировка была включена, она восстанавливается:
    /// пользователь не отключался, значит, трафик должен оставаться
    /// заблокированным. Иначе правила снимаются.
    ///
    /// Возвращает true, если состояние было восстановлено из файла.
    bool restoreFromStateFile(std::string* error = nullptr);

    /// Задаёт путь к файлу состояния.
    void setStateFilePath(const std::string& path);

    /// Возвращает текущее состояние.
    KillSwitchState state() const;

    /// Включена ли блокировка трафика.
    bool blocked() const;

    /// Есть ли сессия, ради которой включена защита.
    bool armed() const;

  private:
    void saveState() const;
    void removeStateFile() const;
    bool loadState(KillSwitchState* state) const;

    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace macpf
} // namespace zae::core
