// Тест переноса результата разбора push-опций ядром в платформенную форму.
//
// Тест не требует сети и прав root: конфигурация ядра собирается вручную
// теми же обратными вызовами, которые ядро вызывает при разборе push-опций.

#include <cstdio>
#include <string>

#include "zae/core/tunnel_config.hpp"

namespace {

int g_checks = 0;
int g_failures = 0;

void check(bool condition, const std::string& what) {
    ++g_checks;
    if (!condition) {
        ++g_failures;
        std::printf("ПРОВАЛ: %s\n", what.c_str());
    }
}

void checkEqual(const std::string& actual, const std::string& expected, const std::string& what) {
    ++g_checks;
    if (actual != expected) {
        ++g_failures;
        std::printf("ПРОВАЛ: %s (получено «%s», ожидалось «%s»)\n", what.c_str(), actual.c_str(),
                    expected.c_str());
    }
}

void checkEqual(int actual, int expected, const std::string& what) {
    ++g_checks;
    if (actual != expected) {
        ++g_failures;
        std::printf("ПРОВАЛ: %s (получено %d, ожидалось %d)\n", what.c_str(), actual, expected);
    }
}

/// Заполняет конфигурацию, которую ядро передало бы адаптеру.
void fillCapture(openvpn::TunBuilderCapture& capture) {
    capture.tun_builder_set_session_name("zae-test");
    capture.tun_builder_set_remote_address("198.51.100.7", false);
    capture.tun_builder_add_address("10.8.0.2", 24, "10.8.0.1", false, false);
    capture.tun_builder_set_mtu(1400);
    capture.tun_builder_add_route("0.0.0.0", 0, -1, false);
    capture.tun_builder_add_route("10.8.0.0", 24, 100, false);
    capture.tun_builder_exclude_route("192.168.0.0", 16, -1, false);
    capture.tun_builder_reroute_gw(true, false, 0);

    openvpn::DnsOptions dns;
    openvpn::DnsServer server;
    server.addresses.push_back(openvpn::DnsAddress("10.8.0.1"));
    dns.servers[1] = server;
    openvpn::DnsServer second;
    second.addresses.push_back(openvpn::DnsAddress("8.8.8.8"));
    dns.servers[2] = second;
    dns.search_domains.push_back(openvpn::DnsDomain("corp.example"));
    capture.tun_builder_set_dns_options(dns);
}

} // namespace

int main() {
    openvpn::TunBuilderCapture capture;
    fillCapture(capture);

    zae::core::EffectiveTunnelConfig config;
    std::string error;
    check(zae::core::effectiveTunnelConfig(capture, config, &error),
          "конфигурация ядра переносится без ошибки");

    checkEqual(config.sessionName, std::string("zae-test"), "имя сессии");
    checkEqual(config.mtu, 1400, "MTU");
    checkEqual(config.remoteAddress, std::string("198.51.100.7"), "адрес сервера");
    check(config.rerouteGateway, "перенаправление шлюза распознано");
    check(!config.blockIPv4, "IPv4 не заблокирован");
    check(!config.blockIPv6, "IPv6 не заблокирован");
    check(!config.blockOutsideDns, "DNS вне туннеля не заблокирован");
    check(config.allowLocalLanAccess, "локальная сеть остаётся вне туннеля");

    checkEqual(static_cast<int>(config.addresses.size()), 1, "количество адресов тун-интерфейса");
    if (!config.addresses.empty()) {
        checkEqual(config.addresses[0].address, std::string("10.8.0.2"), "адрес тун-интерфейса");
        checkEqual(config.addresses[0].prefixLength, 24, "длина префикса тун-интерфейса");
        checkEqual(config.addresses[0].gateway, std::string("10.8.0.1"), "шлюз тун-интерфейса");
        check(!config.addresses[0].ipv6, "адрес тун-интерфейса — IPv4");
    }

    checkEqual(static_cast<int>(config.routes.size()), 2, "количество маршрутов");
    if (config.routes.size() == 2) {
        checkEqual(config.routes[0].address, std::string("0.0.0.0"), "маршрут по умолчанию");
        checkEqual(config.routes[0].prefixLength, 0, "длина префикса маршрута по умолчанию");
        checkEqual(config.routes[1].address, std::string("10.8.0.0"), "маршрут подсети туннеля");
        checkEqual(config.routes[1].metric, 100, "метрика маршрута");
    }

    checkEqual(static_cast<int>(config.excludedRoutes.size()), 1, "количество исключаемых маршрутов");
    if (!config.excludedRoutes.empty()) {
        checkEqual(config.excludedRoutes[0].address, std::string("192.168.0.0"), "исключаемый маршрут");
        checkEqual(config.excludedRoutes[0].prefixLength, 16, "длина префикса исключаемого маршрута");
    }

    checkEqual(static_cast<int>(config.dnsServers.size()), 2, "количество DNS-серверов");
    if (config.dnsServers.size() == 2) {
        checkEqual(config.dnsServers[0].address, std::string("10.8.0.1"), "первый DNS-сервер");
        checkEqual(config.dnsServers[1].address, std::string("8.8.8.8"), "второй DNS-сервер");
        check(!config.dnsServers[0].ipv6, "DNS-сервер — IPv4");
    }

    checkEqual(static_cast<int>(config.searchDomains.size()), 1, "количество доменов поиска");
    if (!config.searchDomains.empty()) {
        checkEqual(config.searchDomains[0], std::string("corp.example"), "домен поиска");
    }

    const std::string json = zae::core::effectiveTunnelConfigToJson(config);
    check(json.find("\"sessionName\":\"zae-test\"") != std::string::npos, "JSON: имя сессии");
    check(json.find("\"mtu\":1400") != std::string::npos, "JSON: MTU");
    check(json.find("\"address\":\"10.8.0.2\"") != std::string::npos, "JSON: адрес тун-интерфейса");
    check(json.find("\"address\":\"0.0.0.0\",\"prefixLength\":0") != std::string::npos, "JSON: маршрут");
    check(json.find("\"address\":\"192.168.0.0\"") != std::string::npos, "JSON: исключаемый маршрут");
    check(json.find("\"address\":\"10.8.0.1\",\"port\":0") != std::string::npos, "JSON: DNS-сервер");
    check(json.find("\"searchDomains\":[\"corp.example\"]") != std::string::npos, "JSON: домены поиска");
    check(json.find("\"rerouteGateway\":true") != std::string::npos, "JSON: перенаправление шлюза");
    check(json.find("\"allowLocalLanAccess\":true") != std::string::npos, "JSON: локальная сеть");

    // Конфигурация без адреса тун-интерфейса неприменима: ядро не прислало
    // адрес, адаптеру нечего настраивать.
    const openvpn::TunBuilderCapture empty;
    zae::core::EffectiveTunnelConfig missing;
    std::string missingError;
    check(!zae::core::effectiveTunnelConfig(empty, missing, &missingError),
          "конфигурация без адреса отвергается");
    check(!missingError.empty(), "причина отказа заполнена");

    std::printf("Проверок: %d, ошибок: %d\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
