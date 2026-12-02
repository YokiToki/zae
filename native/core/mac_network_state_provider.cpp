// Источник состояния сети на macOS.
//
// Файл читает состояние системы штатными утилитами и ничего в ней не
// меняет: единственное исключение — платформенный слой DNS, который
// применяет адреса через модуль macdns.

#include "zae/core/mac_network_state_provider.hpp"

#ifdef __APPLE__

#include "zae/core/mac_dns.hpp"

#include <algorithm>
#include <array>
#include <cstdio>
#include <sstream>
#include <string>
#include <vector>

namespace zae::core {
namespace {

/// Выполняет команду и возвращает её вывод.
std::string runCommand(const std::string& command) {
    std::array<char, 512> buffer{};
    std::string output;

    FILE* pipe = ::popen(command.c_str(), "r");
    if (!pipe) {
        return output;
    }

    while (std::fgets(buffer.data(), static_cast<int>(buffer.size()), pipe) != nullptr) {
        output += buffer.data();
    }
    ::pclose(pipe);

    return output;
}

/// Убирает пробелы по краям строки.
std::string trim(const std::string& value) {
    const auto begin = value.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) {
        return {};
    }
    const auto end = value.find_last_not_of(" \t\r\n");
    return value.substr(begin, end - begin + 1);
}

/// Читает маршрут по умолчанию: интерфейс и шлюз.
void readDefaultRoute(NetworkStateSnapshot* snapshot) {
    const std::string output = runCommand("/sbin/route -n get default");
    if (output.empty()) {
        return;
    }

    std::istringstream stream(output);
    std::string line;
    while (std::getline(stream, line)) {
        const auto colon = line.find(':');
        if (colon == std::string::npos) {
            continue;
        }
        const auto key = trim(line.substr(0, colon));
        const auto value = trim(line.substr(colon + 1));

        if (key == "interface") {
            snapshot->defaultRouteInterface = value;
        } else if (key == "gateway") {
            snapshot->defaultRouteGateway = value;
        }
    }

    snapshot->defaultRouteValid = !snapshot->defaultRouteInterface.empty();
}

/// Читает действующие маршруты IPv4: сеть и интерфейс.
std::vector<std::pair<std::string, std::string>> readRoutes() {
    std::vector<std::pair<std::string, std::string>> routes;

    const std::string output = runCommand("/usr/sbin/netstat -rn -f inet");
    std::istringstream stream(output);
    std::string line;

    while (std::getline(stream, line)) {
        const auto trimmed = trim(line);
        if (trimmed.empty() || trimmed.rfind("Destination", 0) == 0) {
            continue;
        }
        if (trimmed.rfind("Internet:", 0) == 0 || trimmed.rfind("Routing tables", 0) == 0) {
            continue;
        }

        std::istringstream row(trimmed);
        std::string network;
        std::string gateway;
        std::string flags;
        std::string iface;
        row >> network >> gateway >> flags >> iface;
        if (network.empty() || iface.empty()) {
            continue;
        }

        routes.emplace_back(network, iface);
    }

    return routes;
}

/// Читает список интерфейсов системы.
std::vector<std::string> readInterfaces(const std::vector<std::pair<std::string, std::string>>& routes) {
    std::vector<std::string> interfaces;

    const auto add = [&interfaces](const std::string& name) {
        if (name.empty()) {
            return;
        }
        if (std::find(interfaces.begin(), interfaces.end(), name) != interfaces.end()) {
            return;
        }
        interfaces.push_back(name);
    };

    // Интерфейсы видны в таблице маршрутизации: там перечислены utun и
    // сетевые интерфейсы с адресами.
    for (const auto& [network, iface] : routes) {
        (void)network;
        add(iface);
    }

    // Активные utun показываем отдельно: у только что поднятого туннеля
    // маршрутов может ещё не быть.
    const std::string utuns = runCommand("/usr/sbin/ifconfig -l");
    std::istringstream stream(utuns);
    std::string name;
    while (stream >> name) {
        if (name.rfind("utun", 0) == 0) {
            add(name);
        }
    }

    return interfaces;
}

/// Читает адреса DNS, которые система применяет сейчас.
std::vector<std::string> readDnsServers() {
    return macdns::effectiveServers();
}

} // namespace

struct MacNetworkStateProvider::Impl {
};

MacNetworkStateProvider::MacNetworkStateProvider()
    : impl_(std::make_unique<Impl>()) {
}

MacNetworkStateProvider::~MacNetworkStateProvider() = default;

bool MacNetworkStateProvider::capture(NetworkStateSnapshot* snapshot, std::string* error) {
    if (!snapshot) {
        if (error) {
            *error = "снимок состояния не задан";
        }
        return false;
    }

    NetworkStateSnapshot captured;
    captured.valid = true;

    readDefaultRoute(&captured);
    captured.routes = readRoutes();
    captured.interfaces = readInterfaces(captured.routes);
    captured.primaryInterface = captured.defaultRouteInterface;
    captured.dnsServers = readDnsServers();

    *snapshot = std::move(captured);
    return true;
}

MacDnsBackend::MacDnsBackend() = default;
MacDnsBackend::~MacDnsBackend() = default;

bool MacDnsBackend::readServers(std::vector<std::string>* servers, std::string* error) {
    (void)error;
    if (!servers) {
        return false;
    }
    *servers = macdns::effectiveServers();
    return true;
}

bool MacDnsBackend::writeServers(const std::vector<std::string>& servers, std::string* error) {
    // Пустой список означает «убрать ручные адреса»: применяется снимок
    // исходного состояния.
    if (servers.empty()) {
        std::string restoreError;
        if (!macdns::restore(&restoreError)) {
            if (error) {
                *error = restoreError.empty() ? "не удалось восстановить DNS" : restoreError;
            }
            return false;
        }
        return true;
    }

    std::string applyError;
    if (!macdns::applyServers(servers, &applyError)) {
        if (error) {
            *error = applyError.empty() ? "не удалось применить DNS" : applyError;
        }
        return false;
    }
    return true;
}

bool MacDnsBackend::foreignOwnerDetected(std::string* error) {
    (void)error;
    return macdns::foreignClientOwnsSlot();
}

std::shared_ptr<NetworkStateProvider> makeMacNetworkStateProvider() {
    return std::make_shared<MacNetworkStateProvider>();
}

std::shared_ptr<DnsBackend> makeMacDnsBackend() {
    return std::make_shared<MacDnsBackend>();
}

std::shared_ptr<NetworkStateReconciler> makeMacNetworkStateReconciler() {
    // Учёт маршрутов глобальный: сверка видит маршруты всех туннелей
    // процесса и не отбирает маршрут у чужого туннеля.
    auto routes = globalRouteManager();

    auto dns = std::make_shared<DnsManager>(makeMacDnsBackend());

    return std::make_shared<NetworkStateReconciler>(makeMacNetworkStateProvider(), routes, dns);
}

} // namespace zae::core

#else // !__APPLE__

#include <memory>
#include <string>
#include <vector>

namespace zae::core {

// Определение Impl нужно и вне macOS: без него unique_ptr<Impl> в
// заголовке остаётся указателем на неполный тип, и деструктор класса
// не инстанцируется. Именно на этом падала сборка для Android.
struct MacNetworkStateProvider::Impl {
};

MacNetworkStateProvider::MacNetworkStateProvider()
    : impl_(std::make_unique<Impl>()) {
}

MacNetworkStateProvider::~MacNetworkStateProvider() = default;

bool MacNetworkStateProvider::capture(NetworkStateSnapshot*, std::string* error) {
    if (error) {
        *error = "чтение состояния сети доступно только на macOS";
    }
    return false;
}

MacDnsBackend::MacDnsBackend() = default;
MacDnsBackend::~MacDnsBackend() = default;

bool MacDnsBackend::readServers(std::vector<std::string>*, std::string* error) {
    if (error) {
        *error = "управление DNS доступно только на macOS";
    }
    return false;
}

bool MacDnsBackend::writeServers(const std::vector<std::string>&, std::string* error) {
    if (error) {
        *error = "управление DNS доступно только на macOS";
    }
    return false;
}

bool MacDnsBackend::foreignOwnerDetected(std::string* error) {
    if (error) {
        *error = "управление DNS доступно только на macOS";
    }
    return false;
}

std::shared_ptr<NetworkStateProvider> makeMacNetworkStateProvider() {
    return nullptr;
}

std::shared_ptr<DnsBackend> makeMacDnsBackend() {
    return nullptr;
}

} // namespace zae::core

#endif // __APPLE__
