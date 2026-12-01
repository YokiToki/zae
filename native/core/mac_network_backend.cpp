// Платформенный слой реестра сетевого состояния на macOS.
//
// DNS применяется через модуль zae::core::macdns: он умеет уступать слот
// DNS постороннему клиенту OpenVPN и восстанавливать исходные настройки.
// Backend не обходит это поведение.
//
// Маршруты читаются и изменяются штатными утилитами netstat и route —
// теми же, которыми пользуются ядро OpenVPN 3 Core и помощник
// native/helper/network_state. Помощник остаётся отдельной программой, а
// общий модуль не выносится в core: он тянет за собой платформенные
// заголовки, недоступные при сборке ядра для Android.

#include "zae/core/mac_network_backend.hpp"

#ifdef __APPLE__

#include "zae/core/mac_dns.hpp"

#include <algorithm>
#include <array>
#include <cstdio>
#include <iostream>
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

/// Выполняет команду и возвращает признак успеха.
///
/// Команда, вернувшая пустой вывод, считается неуспешной: её текст
/// попадает в error.
bool runCommandChecked(const std::string& command, std::string* error) {
    const std::string output = runCommand(command + " 2>&1");
    if (output.empty()) {
        if (error) {
            *error = "команда не вернула вывода: " + command;
        }
        return false;
    }
    return true;
}

/// Экранирует аргумент командной строки.
std::string shellQuote(const std::string& value) {
    std::string result = "'";
    for (const char c : value) {
        if (c == '\'') {
            result += "'\\''";
        } else {
            result += c;
        }
    }
    result += '\'';
    return result;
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

/// Возвращает список действующих маршрутов IPv4: сеть и интерфейс.
std::vector<std::pair<std::string, std::string>> ipv4Routes() {
    std::vector<std::pair<std::string, std::string>> routes;

    const std::string output = runCommand("/usr/sbin/netstat -rn -f inet");
    std::istringstream stream(output);
    std::string line;

    // Заголовок таблицы пропускается: он начинается со слова
    // «Destination».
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

/// Признак того, что маршрут присутствует в снимке.
bool snapshotHasRoute(const NetworkSnapshot& snapshot, const std::string& network) {
    for (const auto& [prefix, iface] : snapshot.routes) {
        if (prefix == network) {
            return true;
        }
    }
    return false;
}

} // namespace

struct MacNetworkBackend::Impl {
    /// Описание применённых маршрутов — нужно для точного снятия.
    ///
    /// Утилита route не сообщает, какой именно маршрут был добавлен,
    /// поэтому backend помнит, что применял.
    std::vector<RouteResource> appliedRoutes;
};

MacNetworkBackend::MacNetworkBackend()
    : impl_(new Impl()) {
}

MacNetworkBackend::~MacNetworkBackend() {
    delete impl_;
}

bool MacNetworkBackend::applyRoute(const RouteResource& route, std::string* error) {
    if (route.interface.empty() && route.gateway.empty()) {
        if (error) {
            *error = "для маршрута " + route.prefix + " не указан интерфейс или шлюз";
        }
        return false;
    }

    std::string command;
    if (route.defaultRoute) {
        command = "/sbin/route -q change default";
        if (!route.gateway.empty()) {
            command += " " + shellQuote(route.gateway);
        }
        if (!route.interface.empty()) {
            command += " " + shellQuote(route.interface);
        }
    } else {
        command = "/sbin/route -q add -net " + shellQuote(route.prefix);
        if (!route.gateway.empty()) {
            command += " " + shellQuote(route.gateway);
        }
        if (!route.interface.empty()) {
            command += " -interface " + shellQuote(route.interface);
        }
    }

    if (!runCommandChecked(command, error)) {
        return false;
    }

    impl_->appliedRoutes.push_back(route);
    return true;
}

bool MacNetworkBackend::removeRoute(const RouteResource& route, std::string* error) {
    std::string command;
    if (route.defaultRoute) {
        command = "/sbin/route -q delete default";
    } else {
        command = "/sbin/route -q delete -net " + shellQuote(route.prefix);
    }

    if (!runCommandChecked(command, error)) {
        return false;
    }

    impl_->appliedRoutes.erase(
        std::remove_if(impl_->appliedRoutes.begin(), impl_->appliedRoutes.end(),
                       [&](const RouteResource& applied) {
                           return applied.prefix == route.prefix;
                       }),
        impl_->appliedRoutes.end());
    return true;
}

bool MacNetworkBackend::applyDns(const std::vector<std::string>& servers, std::string* error) {
    if (servers.empty()) {
        if (error) {
            *error = "не заданы адреса DNS";
        }
        return false;
    }

    // Слот DNS на macOS общий для всех клиентов OpenVPN. Если им владеет
    // посторонний клиент, ZAE уступает слот: адреса не применяются, но
    // подключение остаётся рабочим.
    if (macdns::conflictDetected()) {
        if (error) {
            *error = "слот DNS занят другим клиентом OpenVPN";
        }
        return false;
    }

    std::string applyError;
    if (!macdns::applyServers(servers, &applyError)) {
        if (error) {
            *error = applyError;
        }
        return false;
    }
    return true;
}

bool MacNetworkBackend::restoreDns(const std::vector<std::string>& snapshotServers,
                                   std::string* error) {
    // Штатное восстановление модуля DNS возвращает настройки, сохранённые
    // перед первым применением. Это ровно состояние, зафиксированное
    // снимком.
    std::string restoreError;
    if (!macdns::restore(&restoreError)) {
        if (error) {
            *error = restoreError;
        }
        return false;
    }

    if (snapshotServers.empty()) {
        return true;
    }

    // Если после восстановления адреса отличаются от снимка (например,
    // сеть сменилась и система вернула свои), применяются адреса снимка.
    const std::vector<std::string> effective = macdns::effectiveServers();
    if (effective == snapshotServers) {
        return true;
    }
    if (macdns::conflictDetected()) {
        // Слот снова у постороннего клиента: чужую конфигурацию не трогаем.
        return true;
    }

    std::string applyError;
    if (!macdns::applyServers(snapshotServers, &applyError)) {
        if (error) {
            *error = applyError;
        }
        return false;
    }
    return true;
}

bool MacNetworkBackend::captureSnapshot(NetworkSnapshot* snapshot, std::string* error) {
    if (!snapshot) {
        if (error) {
            *error = "снимок не задан";
        }
        return false;
    }

    NetworkSnapshot captured;

    // Действующие маршруты системы.
    captured.routes = ipv4Routes();

    // DNS primary-сетевого сервиса: ручные адреса, которые система
    // применяет сейчас.
    captured.dnsServers = macdns::effectiveServers();

    captured.valid = true;
    *snapshot = std::move(captured);
    return true;
}

bool MacNetworkBackend::applySnapshot(const NetworkSnapshot& snapshot, std::string* error) {
    // Маршруты, которых нет в снимке, добавлены нами: их нужно снять.
    const auto current = ipv4Routes();
    for (const auto& [network, iface] : current) {
        if (snapshotHasRoute(snapshot, network)) {
            continue;
        }

        const std::string command = "/sbin/route -q delete -net " + shellQuote(network);
        std::string removeError;
        if (!runCommandChecked(command, &removeError)) {
            // Маршрут мог исчезнуть сам: это не ошибка восстановления.
            std::cerr << "ZaeNetworkBackend: не удалось снять маршрут " << network << ": "
                      << removeError << '\n';
        }
    }

    // DNS возвращается к адресам снимка.
    if (!restoreDns(snapshot.dnsServers, error)) {
        return false;
    }

    return true;
}

std::shared_ptr<NetworkStateBackend> makeMacNetworkBackend() {
    return std::make_shared<MacNetworkBackend>();
}

} // namespace zae::core

#else // !__APPLE__

#include <memory>
#include <string>

namespace zae::core {

MacNetworkBackend::MacNetworkBackend()
    : impl_(nullptr) {
}

MacNetworkBackend::~MacNetworkBackend() = default;

bool MacNetworkBackend::applyRoute(const RouteResource&, std::string* error) {
    if (error) {
        *error = "управление сетью доступно только на macOS";
    }
    return false;
}

bool MacNetworkBackend::removeRoute(const RouteResource&, std::string* error) {
    if (error) {
        *error = "управление сетью доступно только на macOS";
    }
    return false;
}

bool MacNetworkBackend::applyDns(const std::vector<std::string>&, std::string* error) {
    if (error) {
        *error = "управление DNS доступно только на macOS";
    }
    return false;
}

bool MacNetworkBackend::restoreDns(const std::vector<std::string>&, std::string* error) {
    if (error) {
        *error = "управление DNS доступно только на macOS";
    }
    return false;
}

bool MacNetworkBackend::captureSnapshot(NetworkSnapshot*, std::string* error) {
    if (error) {
        *error = "управление сетью доступно только на macOS";
    }
    return false;
}

bool MacNetworkBackend::applySnapshot(const NetworkSnapshot&, std::string* error) {
    if (error) {
        *error = "управление сетью доступно только на macOS";
    }
    return false;
}

std::shared_ptr<NetworkStateBackend> makeMacNetworkBackend() {
    return nullptr;
}

} // namespace zae::core

#endif // __APPLE__
