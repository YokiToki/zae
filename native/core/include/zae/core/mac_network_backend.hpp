// Платформенный слой реестра сетевого состояния на macOS.
//
// Backend выполняет реальные операции с системой, а реестр (network_registry)
// решает, кто каким ресурсом владеет. Разделение сделано намеренно: правила
// владения и разрешения конфликтов проверяются в тестах без привилегий.
//
// DNS применяется через модуль zae::core::macdns: он уже умеет уступать
// слот DNS постороннему клиенту OpenVPN и восстанавливать исходные
// настройки. Backend не обходит это поведение: конфликт с чужим клиентом
// приводит к отказу от применения, а не к борьбе за слот.
//
// Маршруты применяются штатной утилитой route — теми же командами, которыми
// пользуется ядро OpenVPN 3 Core.

#pragma once

#include <memory>
#include <string>

#include "zae/core/network_registry.hpp"

namespace zae::core {

/// Реализация платформенного слоя реестра для macOS.
class MacNetworkBackend final : public NetworkStateBackend {
  public:
    MacNetworkBackend();
    ~MacNetworkBackend() override;

    MacNetworkBackend(const MacNetworkBackend&) = delete;
    MacNetworkBackend& operator=(const MacNetworkBackend&) = delete;

    /// Применяет маршрут.
    ///
    /// Применяется маршрут по умолчанию либо подсеть через указанный
    /// интерфейс и шлюз.
    bool applyRoute(const RouteResource& route, std::string* error) override;

    /// Снимает маршрут.
    bool removeRoute(const RouteResource& route, std::string* error) override;

    /// Применяет системный DNS.
    ///
    /// Если слот DNS держит посторонний клиент OpenVPN, адреса не
    /// применяются: метод возвращает true, а в error записывается
    /// описание ситуации. Бороться за слот бессмысленно.
    bool applyDns(const std::vector<std::string>& servers, std::string* error) override;

    /// Возвращает DNS к состоянию снимка.
    ///
    /// Сначала используется штатное восстановление модуля DNS, затем —
    /// адреса из снимка, если они отличаются от действующих.
    bool restoreDns(const std::vector<std::string>& snapshotServers, std::string* error) override;

    /// Снимает снимок маршрутов и DNS.
    bool captureSnapshot(NetworkSnapshot* snapshot, std::string* error) override;

    /// Возвращает состояние к снимку.
    ///
    /// Маршруты, которых нет в снимке, снимаются; отсутствующие маршруты
    /// снимка добавляются; DNS возвращается к адресам снимка.
    bool applySnapshot(const NetworkSnapshot& snapshot, std::string* error) override;

  private:
    struct Impl;
    Impl* impl_;
};

/// Создаёт платформенный слой реестра для macOS.
///
/// Вне macOS возвращается nullptr: реестру нечем управлять.
std::shared_ptr<NetworkStateBackend> makeMacNetworkBackend();

} // namespace zae::core
