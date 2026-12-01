// Перенос результата разбора push-опций ядром в платформенно-нейтральный вид.
//
// Ядро OpenVPN 3 Core накапливает разобранные push-опции в TunBuilderCapture:
// адреса тун-интерфейса, маршруты, исключаемые маршруты, DNS-серверы,
// домены поиска, MTU. Здесь эти данные переносятся в EffectiveTunnelConfig —
// форму, которой пользуются платформенные адаптеры (macOS: utun и сетевой
// сервис, Android: VpnService.Builder).

#include "zae/core/tunnel_config.hpp"

#include <cstdio>
#include <sstream>

namespace zae::core {
namespace {

/// Признак IPv6-адреса: в текстовом виде содержит двоеточие.
bool looksLikeIpv6(const std::string& address) {
    return address.find(':') != std::string::npos;
}

/// Экранирует строку для включения в JSON.
std::string jsonEscape(const std::string& value) {
    std::string result;
    result.reserve(value.size() + 8);
    for (const char c : value) {
        switch (c) {
        case '"':
            result += "\\\"";
            break;
        case '\\':
            result += "\\\\";
            break;
        case '\n':
            result += "\\n";
            break;
        case '\r':
            result += "\\r";
            break;
        case '\t':
            result += "\\t";
            break;
        default:
            if (static_cast<unsigned char>(c) < 0x20) {
                char buffer[8];
                std::snprintf(buffer, sizeof(buffer), "\\u%04x", static_cast<unsigned char>(c));
                result += buffer;
            } else {
                result += c;
            }
            break;
        }
    }
    return result;
}

/// Печатает JSON-строку.
std::string jsonString(const std::string& value) {
    return "\"" + jsonEscape(value) + "\"";
}

/// Печатает JSON-число.
std::string jsonNumber(long long value) {
    return std::to_string(value);
}

/// Печатает JSON-логическое значение.
std::string jsonBool(bool value) {
    return value ? "true" : "false";
}

/// Печатает список строк.
std::string jsonStringArray(const std::vector<std::string>& values) {
    std::string result = "[";
    for (size_t i = 0; i < values.size(); ++i) {
        if (i) {
            result += ',';
        }
        result += jsonString(values[i]);
    }
    result += ']';
    return result;
}

/// Печатает список маршрутов.
std::string jsonRoutes(const std::vector<TunnelRoute>& routes) {
    std::string result = "[";
    for (size_t i = 0; i < routes.size(); ++i) {
        const auto& route = routes[i];
        if (i) {
            result += ',';
        }
        result += "{\"address\":";
        result += jsonString(route.address);
        result += ",\"prefixLength\":";
        result += jsonNumber(route.prefixLength);
        result += ",\"metric\":";
        result += jsonNumber(route.metric);
        result += ",\"ipv6\":";
        result += jsonBool(route.ipv6);
        result += '}';
    }
    result += ']';
    return result;
}

} // namespace

std::string EffectiveTunnelConfig::describe() const {
    std::ostringstream os;
    os << "session=" << sessionName << " mtu=" << mtu;
    if (!remoteAddress.empty()) {
        os << " remote=" << remoteAddress;
    }
    os << " rerouteGateway=" << (rerouteGateway ? "yes" : "no");
    os << " blockIPv4=" << (blockIPv4 ? "yes" : "no");
    os << " blockIPv6=" << (blockIPv6 ? "yes" : "no");
    os << " blockOutsideDns=" << (blockOutsideDns ? "yes" : "no");
    os << " localLan=" << (allowLocalLanAccess ? "outside" : "inside");

    os << " addresses=[";
    for (size_t i = 0; i < addresses.size(); ++i) {
        if (i) {
            os << ' ';
        }
        os << addresses[i].address << '/' << addresses[i].prefixLength;
        if (!addresses[i].gateway.empty()) {
            os << " via " << addresses[i].gateway;
        }
        if (addresses[i].ipv6) {
            os << " [IPv6]";
        }
    }
    os << ']';

    os << " routes=[";
    for (size_t i = 0; i < routes.size(); ++i) {
        if (i) {
            os << ' ';
        }
        os << routes[i].address << '/' << routes[i].prefixLength;
        if (routes[i].metric >= 0) {
            os << " [METRIC=" << routes[i].metric << ']';
        }
        if (routes[i].ipv6) {
            os << " [IPv6]";
        }
    }
    os << ']';

    os << " excludedRoutes=[";
    for (size_t i = 0; i < excludedRoutes.size(); ++i) {
        if (i) {
            os << ' ';
        }
        os << excludedRoutes[i].address << '/' << excludedRoutes[i].prefixLength;
    }
    os << ']';

    os << " dns=[";
    for (size_t i = 0; i < dnsServers.size(); ++i) {
        if (i) {
            os << ' ';
        }
        os << dnsServers[i].address;
        if (dnsServers[i].port > 0 && dnsServers[i].port != 53) {
            os << ':' << dnsServers[i].port;
        }
    }
    os << ']';

    if (!searchDomains.empty()) {
        os << " searchDomains=[";
        for (size_t i = 0; i < searchDomains.size(); ++i) {
            if (i) {
                os << ' ';
            }
            os << searchDomains[i];
        }
        os << ']';
    }

    return os.str();
}

bool effectiveTunnelConfig(const openvpn::TunBuilderCapture& capture,
                            EffectiveTunnelConfig& out,
                            std::string* error) {
    out = EffectiveTunnelConfig{};

    out.sessionName = capture.session_name;
    out.mtu = capture.mtu;
    out.remoteAddress = capture.remote_address.address;
    out.rerouteGateway = capture.reroute_gw.ipv4 || capture.reroute_gw.ipv6;
    out.blockIPv4 = capture.block_ipv4;
    out.blockIPv6 = capture.block_ipv6;
    out.blockOutsideDns = capture.block_outside_dns;

    for (const auto& address : capture.tunnel_addresses) {
        TunnelAddress item;
        item.address = address.address;
        item.prefixLength = address.prefix_length;
        item.gateway = address.gateway;
        item.ipv6 = address.ipv6;
        item.net30 = address.net30;
        out.addresses.push_back(item);
    }

    for (const auto& route : capture.add_routes) {
        TunnelRoute item;
        item.address = route.address;
        item.prefixLength = route.prefix_length;
        item.metric = route.metric;
        item.ipv6 = route.ipv6;
        out.routes.push_back(item);
    }

    for (const auto& route : capture.exclude_routes) {
        TunnelRoute item;
        item.address = route.address;
        item.prefixLength = route.prefix_length;
        item.metric = route.metric;
        item.ipv6 = route.ipv6;
        out.excludedRoutes.push_back(item);
    }

    // Ядро хранит DNS-серверы в карте по приоритету: чем меньше ключ, тем
    // выше приоритет. Обход карты идёт по возрастанию ключа, поэтому порядок
    // приоритета сохраняется.
    for (const auto& entry : capture.dns_options.servers) {
        const auto& server = entry.second;
        for (const auto& address : server.addresses) {
            TunnelDnsServer item;
            item.address = address.address;
            item.port = static_cast<int>(address.port);
            item.ipv6 = looksLikeIpv6(address.address);
            out.dnsServers.push_back(item);
        }
    }

    for (const auto& domain : capture.dns_options.search_domains) {
        out.searchDomains.push_back(domain.domain);
    }

    // Исключаемые маршруты появляются, когда локальная сеть остаётся вне
    // туннеля: так ядро помечает политику подключения.
    out.allowLocalLanAccess = !out.excludedRoutes.empty();

    if (out.addresses.empty()) {
        if (error) {
            *error = "сервер не прислал адрес тун-интерфейса";
        }
        return false;
    }

    return true;
}

std::string effectiveTunnelConfigToJson(const EffectiveTunnelConfig& config) {
    std::string result = "{";
    result += "\"sessionName\":" + jsonString(config.sessionName);
    result += ",\"mtu\":" + jsonNumber(config.mtu);
    result += ",\"remoteAddress\":" + jsonString(config.remoteAddress);
    result += ",\"rerouteGateway\":" + jsonBool(config.rerouteGateway);
    result += ",\"blockIPv4\":" + jsonBool(config.blockIPv4);
    result += ",\"blockIPv6\":" + jsonBool(config.blockIPv6);
    result += ",\"blockOutsideDns\":" + jsonBool(config.blockOutsideDns);
    result += ",\"allowLocalLanAccess\":" + jsonBool(config.allowLocalLanAccess);

    result += ",\"addresses\":[";
    for (size_t i = 0; i < config.addresses.size(); ++i) {
        const auto& address = config.addresses[i];
        if (i) {
            result += ',';
        }
        result += "{\"address\":";
        result += jsonString(address.address);
        result += ",\"prefixLength\":";
        result += jsonNumber(address.prefixLength);
        result += ",\"gateway\":";
        result += jsonString(address.gateway);
        result += ",\"ipv6\":";
        result += jsonBool(address.ipv6);
        result += ",\"net30\":";
        result += jsonBool(address.net30);
        result += '}';
    }
    result += ']';

    result += ",\"routes\":" + jsonRoutes(config.routes);
    result += ",\"excludedRoutes\":" + jsonRoutes(config.excludedRoutes);

    result += ",\"dnsServers\":[";
    for (size_t i = 0; i < config.dnsServers.size(); ++i) {
        const auto& dns = config.dnsServers[i];
        if (i) {
            result += ',';
        }
        result += "{\"address\":";
        result += jsonString(dns.address);
        result += ",\"port\":";
        result += jsonNumber(dns.port);
        result += ",\"ipv6\":";
        result += jsonBool(dns.ipv6);
        result += '}';
    }
    result += ']';

    result += ",\"searchDomains\":" + jsonStringArray(config.searchDomains);
    result += '}';
    return result;
}

} // namespace zae::core
