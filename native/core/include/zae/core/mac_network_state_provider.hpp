// Источник состояния сети на macOS.
//
// Источник читает фактическое состояние системы: основной интерфейс,
// маршрут по умолчанию, действующие маршруты и адреса DNS. Именно эти
// данные нужны сверке, чтобы понять, что после смены сети туннель потерял.
//
// Используются штатные системные утилиты (/sbin/route, /usr/sbin/netstat,
// /usr/sbin/scutil) — те же, которыми ядро OpenVPN 3 Core настраивает сеть,
// поэтому источник видит ровно то, что видит ядро.
//
// Заголовок не включает заголовки ядра OpenVPN 3: он собирается и под
// Android, где файла реализации нет.

#pragma once

#include <memory>
#include <string>
#include <vector>

#include "zae/core/dns_manager.hpp"
#include "zae/core/network_state_reconciler.hpp"

namespace zae::core {

/// Источник состояния сети на macOS.
class MacNetworkStateProvider final : public NetworkStateProvider {
  public:
    MacNetworkStateProvider();
    ~MacNetworkStateProvider() override;

    MacNetworkStateProvider(const MacNetworkStateProvider&) = delete;
    MacNetworkStateProvider& operator=(const MacNetworkStateProvider&) = delete;

    /// Снимает текущее состояние сети.
    ///
    /// Метод ничего не меняет в системе: он только читает.
    bool capture(NetworkStateSnapshot* snapshot, std::string* error) override;

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

/// Платформенный слой DNS на macOS.
///
/// Работает через модуль zae::core::macdns: тот умеет уступать слот DNS
/// постороннему клиенту OpenVPN и восстанавливать исходные адреса.
class MacDnsBackend final : public DnsBackend {
  public:
    MacDnsBackend();
    ~MacDnsBackend() override;

    MacDnsBackend(const MacDnsBackend&) = delete;
    MacDnsBackend& operator=(const MacDnsBackend&) = delete;

    bool readServers(std::vector<std::string>* servers, std::string* error) override;

    bool writeServers(const std::vector<std::string>& servers, std::string* error) override;

    bool foreignOwnerDetected(std::string* error) override;
};

/// Создаёт источник состояния сети для macOS.
///
/// Вне macOS возвращается nullptr: состояние сети читать нечем.
std::shared_ptr<NetworkStateProvider> makeMacNetworkStateProvider();

/// Создаёт платформенный слой DNS для macOS.
///
/// Вне macOS возвращается nullptr.
std::shared_ptr<DnsBackend> makeMacDnsBackend();

/// Создаёт сверку состояния сети для macOS.
///
/// Сверка использует глобальный учёт занятых маршрутов и платформенный слой
/// DNS, поэтому восстановление после смены сети учитывает маршруты других
/// туннелей и уступает слот DNS постороннему клиенту.
///
/// Вне macOS возвращается nullptr: сверять нечего.
std::shared_ptr<NetworkStateReconciler> makeMacNetworkStateReconciler();

} // namespace zae::core
