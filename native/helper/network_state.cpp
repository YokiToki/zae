// Чтение состояния сетевого стека macOS.
//
// Используются штатные системные утилиты (/sbin/route, /usr/sbin/netstat):
// это ровно те же команды, которыми ядро OpenVPN 3 Core настраивает и
// снимает маршруты, поэтому проверки помощника видят фактическое
// состояние системы.

#include "network_state.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <cstdio>
#include <sstream>
#include <string>

#include <CoreFoundation/CoreFoundation.h>
#include <SystemConfiguration/SystemConfiguration.h>

namespace zae::helper {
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

/// Вырезает пробелы по краям строки.
std::string trim(const std::string& value) {
    const auto begin = value.find_first_not_of(" \t\r\n");
    if (begin == std::string::npos) {
        return {};
    }
    const auto end = value.find_last_not_of(" \t\r\n");
    return value.substr(begin, end - begin + 1);
}

/// Копирует значение CFString в std::string.
std::string copyString(CFTypeRef value) {
    if (!value || CFGetTypeID(value) != CFStringGetTypeID()) {
        return {};
    }

    std::array<char, 1024> buffer{};
    if (!CFStringGetCString(static_cast<CFStringRef>(value), buffer.data(),
                             static_cast<CFIndex>(buffer.size()), kCFStringEncodingUTF8)) {
        return {};
    }
    return std::string(buffer.data());
}

/// Копирует массив строк CFArray в строку через запятую.
std::string copyStringArray(CFTypeRef value) {
    if (!value || CFGetTypeID(value) != CFArrayGetTypeID()) {
        return {};
    }

    const auto array = static_cast<CFArrayRef>(value);
    const auto count = CFArrayGetCount(array);
    std::string result;
    for (CFIndex i = 0; i < count; ++i) {
        const auto item = copyString(CFArrayGetValueAtIndex(array, i));
        if (item.empty()) {
            continue;
        }
        if (!result.empty()) {
            result += ", ";
        }
        result += item;
    }
    return result;
}

/// Читает значение из динамического хранилища по ключу.
CFTypeRef copyStoreValue(SCDynamicStoreRef store, CFStringRef key) {
    if (!store || !key) {
        return nullptr;
    }
    return SCDynamicStoreCopyValue(store, key);
}

} // namespace

DefaultRoute queryDefaultRoute() {
    DefaultRoute route;

    const auto output = runCommand("/sbin/route -n get default");
    if (output.empty()) {
        return route;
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
            route.interface = value;
        } else if (key == "gateway") {
            route.gateway = value;
        }
    }

    route.valid = !route.interface.empty();
    return route;
}

std::vector<std::string> activeUtunInterfaces() {
    std::vector<std::string> interfaces;

    const auto output = runCommand("/usr/sbin/netstat -rn -f inet");
    std::istringstream stream(output);
    std::string line;

    // Заголовок состоит из двух строк, их пропускаем.
    std::getline(stream, line);
    std::getline(stream, line);

    while (std::getline(stream, line)) {
        const auto destination = trim(line);
        if (destination.empty() || destination == "Destination") {
            continue;
        }

        std::istringstream row(line);
        std::string network;
        std::string gateway;
        std::string flags;
        std::string iface;
        row >> network >> gateway >> flags >> iface;

        if (iface.rfind("utun", 0) == 0 &&
            std::find(interfaces.begin(), interfaces.end(), iface) == interfaces.end()) {
            interfaces.push_back(iface);
        }
    }

    return interfaces;
}

bool isFullTunnelActive() {
    const auto route = queryDefaultRoute();
    if (!route.valid) {
        return false;
    }
    return route.interface.rfind("utun", 0) == 0;
}

std::vector<std::pair<std::string, std::string>> ipv4Routes() {
    std::vector<std::pair<std::string, std::string>> routes;

    const auto output = runCommand("/usr/sbin/netstat -rn -f inet");
    std::istringstream stream(output);
    std::string line;

    std::getline(stream, line);
    std::getline(stream, line);

    while (std::getline(stream, line)) {
        std::istringstream row(line);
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

DnsState queryDnsState() {
    DnsState state;

    auto store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns-state"), nullptr, nullptr);
    if (!store) {
        return state;
    }

    // Primary-сервис: именно его DNS-слот использует ядро OpenVPN 3.
    CFTypeRef global = copyStoreValue(store, CFSTR("State:/Network/Global/IPv4"));
    if (global && CFGetTypeID(global) == CFDictionaryGetTypeID()) {
        state.primaryService =
            copyString(CFDictionaryGetValue(static_cast<CFDictionaryRef>(global),
                                            CFSTR("PrimaryService")));
    }
    if (global) {
        CFRelease(global);
    }

    if (!state.primaryService.empty()) {
        CFStringRef key = CFStringCreateWithFormat(kCFAllocatorDefault, nullptr,
                                                   CFSTR("Setup:/Network/Service/%s/DNS"),
                                                   state.primaryService.c_str());
        if (key) {
            CFTypeRef setup = copyStoreValue(store, key);
            if (setup && CFGetTypeID(setup) == CFDictionaryGetTypeID()) {
                const auto dict = static_cast<CFDictionaryRef>(setup);
                state.setupServers = copyStringArray(CFDictionaryGetValue(dict, CFSTR("ServerAddresses")));
                state.setupSearchDomains =
                    copyStringArray(CFDictionaryGetValue(dict, CFSTR("SearchDomains")));
            }
            if (setup) {
                CFRelease(setup);
            }
            CFRelease(key);
        }

        // Эффективная конфигурация сервиса: её читает scutil --dns.
        CFStringRef stateKey = CFStringCreateWithFormat(kCFAllocatorDefault, nullptr,
                                                        CFSTR("State:/Network/Service/%s/DNS"),
                                                        state.primaryService.c_str());
        if (stateKey) {
            CFTypeRef effective = copyStoreValue(store, stateKey);
            if (effective && CFGetTypeID(effective) == CFDictionaryGetTypeID()) {
                const auto dict = static_cast<CFDictionaryRef>(effective);
                state.stateServers = copyStringArray(CFDictionaryGetValue(dict, CFSTR("ServerAddresses")));
            }
            if (effective) {
                CFRelease(effective);
            }
            CFRelease(stateKey);
        }
    }

    // Split-DNS слот ядра: State:/Network/Service/OpenVPNConnect/DNS.
    CFTypeRef split = copyStoreValue(store, CFSTR("State:/Network/Service/OpenVPNConnect/DNS"));
    if (split && CFGetTypeID(split) == CFDictionaryGetTypeID()) {
        const auto dict = static_cast<CFDictionaryRef>(split);
        state.splitServers = copyStringArray(CFDictionaryGetValue(dict, CFSTR("ServerAddresses")));
        state.splitDomains =
            copyStringArray(CFDictionaryGetValue(dict, CFSTR("SupplementalMatchDomains")));
    }
    if (split) {
        CFRelease(split);
    }

    CFRelease(store);
    state.valid = true;
    return state;
}

bool applyDnsServers(const std::string& zone, const std::string& address) {
    // Пустой адрес означает «убрать адреса»: так имитируется сброс DNS,
    // который выполняет штатный механизм ядра при разрыве туннеля.
    auto store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns-state"), nullptr, nullptr);
    if (!store) {
        return false;
    }

    // Primary-сервис: тот же, что использует ядро OpenVPN 3.
    std::string primaryService;
    CFTypeRef global = copyStoreValue(store, CFSTR("State:/Network/Global/IPv4"));
    if (global && CFGetTypeID(global) == CFDictionaryGetTypeID()) {
        primaryService =
            copyString(CFDictionaryGetValue(static_cast<CFDictionaryRef>(global),
                                            CFSTR("PrimaryService")));
    }
    if (global) {
        CFRelease(global);
    }

    if (primaryService.empty()) {
        CFRelease(store);
        return false;
    }

    const bool useSetup = (zone == "setup");
    CFStringRef key = CFStringCreateWithFormat(kCFAllocatorDefault, nullptr,
                                               useSetup ? CFSTR("Setup:/Network/Service/%s/DNS")
                                                       : CFSTR("State:/Network/Service/%s/DNS"),
                                               primaryService.c_str());

    bool ok = false;
    if (key) {
        CFTypeRef current = copyStoreValue(store, key);
        CFMutableDictionaryRef dict = nullptr;
        if (current && CFGetTypeID(current) == CFDictionaryGetTypeID()) {
            dict = CFDictionaryCreateMutableCopy(kCFAllocatorDefault, 0, static_cast<CFDictionaryRef>(current));
        } else {
            dict = CFDictionaryCreateMutable(kCFAllocatorDefault, 0, &kCFTypeDictionaryKeyCallBacks,
                                              &kCFTypeDictionaryValueCallBacks);
        }
        if (current) {
            CFRelease(current);
        }

        if (dict) {
            if (address.empty()) {
                // Убираем адреса: без них система остаётся без DNS.
                CFDictionaryRemoveValue(dict, CFSTR("ServerAddresses"));
                ok = SCDynamicStoreSetValue(store, key, dict);
            } else {
                const auto servers = CFArrayCreateMutable(kCFAllocatorDefault, 0, &kCFTypeArrayCallBacks);
                const auto value = CFStringCreateWithCString(kCFAllocatorDefault, address.c_str(),
                                                             kCFStringEncodingUTF8);
                if (servers && value) {
                    CFArrayAppendValue(servers, value);
                    CFDictionarySetValue(dict, CFSTR("ServerAddresses"), servers);

                    int searchOrder = 5000;
                    const auto order = CFNumberCreate(kCFAllocatorDefault, kCFNumberSInt32Type, &searchOrder);
                    if (order) {
                        CFDictionarySetValue(dict, CFSTR("SearchOrder"), order);
                        CFRelease(order);
                    }
                    ok = SCDynamicStoreSetValue(store, key, dict);
                }
                if (servers) {
                    CFRelease(servers);
                }
                if (value) {
                    CFRelease(value);
                }
            }
            CFRelease(dict);
        }
        CFRelease(key);
    }

    if (ok && !useSetup) {
        // Состояние изменено — система должна перечитать конфигурацию.
        SCDynamicStoreNotifyValue(store, CFSTR("Setup:/Network/Global/IPv4"));
    }

    CFRelease(store);
    return ok;
}

bool resolvesHostname(const std::string& hostname, int timeoutSeconds) {
    if (hostname.empty()) {
        return false;
    }
    if (timeoutSeconds < 1) {
        timeoutSeconds = 1;
    }

    // Ожидание ограничено: если резолвер недоступен, запрос может
    // висеть до таймаута системного резолвера.
    const auto command = "dscacheutil -q host -a name " + hostname;
    std::array<char, 512> buffer{};
    FILE* pipe = ::popen(command.c_str(), "r");
    if (!pipe) {
        return false;
    }

    bool found = false;
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(timeoutSeconds);
    while (std::chrono::steady_clock::now() < deadline) {
        if (std::fgets(buffer.data(), static_cast<int>(buffer.size()), pipe) != nullptr) {
            const std::string line = trim(buffer.data());
            if (line.rfind("ip_address:", 0) == 0 || line.rfind("ipv6_address:", 0) == 0) {
                found = true;
                break;
            }
            continue;
        }
        // Данные закончились: имя не разрешено.
        break;
    }
    ::pclose(pipe);
    return found;
}

} // namespace zae::helper
