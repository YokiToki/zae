// Сетевой адаптер macOS: применяет к системе конфигурацию, вычисленную
// ядром OpenVPN 3 Core из push-опций сервера.

#include "zae/core/mac_tun_adapter.hpp"

#ifdef __APPLE__

// Заголовки ядра OpenVPN 3 используют макросы логирования, которые
// определены только внутри единиц трансляции ядра. Подключаем модуль
// журналирования первым.
#include <openvpn/log/logbase.hpp>

#include <client/ovpncli.hpp>

#include <openvpn/tun/layer.hpp>
#include <openvpn/tun/mac/client/tunsetup.hpp>

#include "zae/core/mac_dns.hpp"
#include "zae/core/network_safety.hpp"
#include "zae/core/route_manager.hpp"

#include <algorithm>
#include <iostream>
#include <memory>
#include <mutex>
#include <sstream>
#include <utility>
#include <vector>

#include <unistd.h>

namespace zae::core {
namespace {

/// Переносит DNS-опции ядра в настройки ZAE.
///
/// Правила отбора повторяют штатную реализацию ядра (MacDNS::Config):
/// пропускаются серверы с DNSSEC, с защищённым транспортом (DoT/DoH) и с
/// нестандартным портом — macOS не умеет применять такие адреса.
bool collectDns(const openvpn::TunBuilderCapture& capture, macdns::DnsSettings& settings) {
    const auto& servers = capture.dns_options.servers;
    if (servers.empty()) {
        return false;
    }

    for (const auto& [priority, server] : servers) {
        (void)priority;
        const bool dnssec = server.dnssec == openvpn::DnsServer::Security::Yes;
        const bool secureTransport = server.transport == openvpn::DnsServer::Transport::HTTPS
                                     || server.transport == openvpn::DnsServer::Transport::TLS;
        const bool customPort = std::any_of(server.addresses.begin(),
                                             server.addresses.end(),
                                             [](const openvpn::DnsAddress& address) {
                                                 return address.port != 0 && address.port != 53;
                                             });
        if (dnssec || secureTransport || customPort) {
            continue;
        }

        for (const auto& address : server.addresses) {
            settings.servers.push_back(address.address);
        }
        for (const auto& domain : server.domains) {
            settings.matchDomains.push_back(domain.domain);
        }
        break;
    }

    if (settings.servers.empty()) {
        return false;
    }

    for (const auto& search : capture.dns_options.search_domains) {
        settings.searchDomains.push_back(search.domain);
    }

    // Перехват всего DNS нужен, когда сервер прислал адреса и не ограничил
    // их доменами. Если домены заданы, это split-DNS: системные настройки
    // менять нельзя, иначе запросы ко всем доменам уйдут в туннель.
    settings.redirectAll = settings.matchDomains.empty() || capture.reroute_gw.ipv4;
    return true;
}

/// Собирает текстовый префикс маршрута ядра.
///
/// Префикс нужен учёту занятых маршрутов: он сравнивается с префиксами
/// других туннелей.
std::string routePrefix(const openvpn::TunBuilderCapture::Route& route) {
    return route.address + "/" + std::to_string(route.prefix_length);
}

/// Убирает из конфигурации маршруты, занятые другими туннелями.
///
/// Правило «чужое не трогаем»: маршрут другого туннеля не отбирается и не
/// перезаписывается — он просто исключается из применения. Туннель при
/// этом остаётся рабочим, а причины исключения возвращаются вызывающему
/// коду понятными сообщениями.
std::vector<std::string> filterConflictingRoutes(openvpn::TunBuilderCapture& capture,
                                                  const std::string& sessionId) {
    std::vector<std::string> warnings;

    auto ledger = globalRouteManager();
    if (!ledger) {
        return warnings;
    }

    // Маршруты, которые сервер прислал в push-опциях.
    std::vector<RouteClaim> pushRoutes;

    for (const auto& route : capture.add_routes) {
        if (route.ipv6) {
            // Учёт ведётся только для IPv4: подсети IPv6 в нём не описаны.
            continue;
        }

        RouteClaim parsed;
        if (!parseTunnelRoute(routePrefix(route), &parsed)) {
            continue;
        }

        pushRoutes.push_back(parsed);
    }

    // Перенаправление всего трафика равносильно маршруту по умолчанию.
    if (capture.reroute_gw.ipv4) {
        RouteClaim defaultRoute;
        defaultRoute.prefix = "default";
        defaultRoute.defaultRoute = true;
        defaultRoute.subnet = Subnet{0, 0};
        pushRoutes.push_back(defaultRoute);
    }

    const auto decision = decidePushRoutes(sessionId, pushRoutes, *ledger);

    for (const auto& warning : decision.warnings) {
        warnings.push_back(warning);
    }

    // Конфликтующие подсети исключаются из применения: чужой маршрут
    // остаётся нетронутым.
    std::vector<openvpn::TunBuilderCapture::Route> kept;
    kept.reserve(capture.add_routes.size());

    for (const auto& route : capture.add_routes) {
        if (route.ipv6) {
            kept.push_back(route);
            continue;
        }

        RouteClaim parsed;
        if (!parseTunnelRoute(routePrefix(route), &parsed)) {
            kept.push_back(route);
            continue;
        }

        const bool allowed = std::any_of(decision.allowed.begin(), decision.allowed.end(),
                                         [&](const RouteClaim& candidate) {
                                             return candidate.prefix == parsed.prefix;
                                         });
        if (allowed) {
            kept.push_back(route);
        }
    }

    capture.add_routes = std::move(kept);

    // Маршрут по умолчанию, занятый другим туннелем, не применяется: иначе
    // работающий туннель потерял бы связь.
    if (decision.defaultRouteBlocked) {
        capture.reroute_gw.ipv4 = false;
        capture.reroute_gw.flags = 0;
    }

    return warnings;
}

} // namespace

struct MacTunAdapter::Impl {
    /// Штатная реализация upstream: utun, адреса и маршруты.
    std::unique_ptr<openvpn::TunMac::Setup> setup;

    /// Имя созданного интерфейса (utunN).
    std::string ifaceName;

    /// Применены ли настройки DNS (нужно для восстановления).
    bool dnsApplied = false;

    /// Описание применённых настроек DNS.
    std::string dnsDescription;

    /// Состояние системного DNS: applied, conflict, split или none.
    std::string dnsState = "none";

    /// Адреса DNS, объявленные сервером для туннеля.
    std::vector<std::string> dnsServers;

    /// Защищает состояние: его читает поток IPC, а пишет поток соединения.
    mutable std::mutex mutex;

    /// Идентификатор сессии.
    ///
    /// Нужен для сверки push-маршрутов с маршрутами других туннелей:
    /// собственные маршруты сессии конфликтом не считаются.
    std::string sessionId;

    /// Предупреждения о маршрутах, не применённых из-за конфликта.
    std::vector<std::string> routeWarnings;

    /// Разрешил ли пользователь IPv6 явно.
    bool ipv6OptIn = false;

    /// Требует ли профиль блокировки IPv6.
    bool ipv6BlockRequested = false;

    /// Контроллер kill switch: через него объявляется блокировка IPv6.
    std::shared_ptr<macpf::KillSwitch> killSwitch;
};

MacTunAdapter::MacTunAdapter()
    : impl_(new Impl()) {
}

MacTunAdapter::~MacTunAdapter() {
    teardown();
    delete impl_;
}

int MacTunAdapter::establishConfig(openvpn::TunBuilderCapture& capture, std::string* error) {
    // DNS забираем сами: штатный механизм ядра на macOS отключён (он работает
    // в общем с другими клиентами OpenVPN пространстве имён и затирает
    // состояние друг друга).
    //
    // Запись выполняется тем же путём, что и в штатном механизме: в зону
    // Setup динамического хранилища. Путь через конфигурацию сервиса
    // оставлен запасным: он пересобирает зону Setup заново, и служебные
    // ключи других клиентов OpenVPN при этом теряются.
    macdns::DnsSettings dnsSettings;
    const bool hasDns = collectDns(capture, dnsSettings);
    capture.reset_dns_options();

    // Маршруты сервера сверяются с маршрутами других туннелей: чужой
    // маршрут не отбирается, конфликтующий — исключается из применения.
    // Туннель при этом не отключается: он продолжает работать, а причина
    // исключения попадает в сведения о туннеле.
    std::string sessionId;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        sessionId = impl_->sessionId;
    }
    const auto routeWarnings = filterConflictingRoutes(capture, sessionId);
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->routeWarnings = routeWarnings;
    }

    // Политика IPv6.
    //
    // По умолчанию IPv6 заблокирован: в full-туннеле маршрут по умолчанию
    // для IPv6 не должен уходить в туннель (иначе трафик ушёл бы мимо
    // туннеля), в split-туннеле IPv6 разрешается только по явному opt-in
    // пользователя.
    //
    // Решение принимает чистая логика (decideIpv6Policy), а здесь оно
    // переносится в систему: интерфейс не настраивается под IPv6, а
    // исходящий IPv6 блокируется правилом pf.
    bool ipv6OptIn = false;
    bool ipv6BlockRequested = false;
    std::shared_ptr<macpf::KillSwitch> killSwitch;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        ipv6OptIn = impl_->ipv6OptIn;
        ipv6BlockRequested = impl_->ipv6BlockRequested;
        killSwitch = impl_->killSwitch;
    }

    bool tunnelHasIpv6 = false;
    for (const auto& address : capture.tunnel_addresses) {
        if (address.ipv6) {
            tunnelHasIpv6 = true;
            break;
        }
    }
    if (!tunnelHasIpv6) {
        for (const auto& route : capture.add_routes) {
            if (route.ipv6) {
                tunnelHasIpv6 = true;
                break;
            }
        }
    }

    safety::Ipv6PolicyInput ipv6Input;
    ipv6Input.fullTunnel = capture.reroute_gw.ipv4;
    ipv6Input.userOptIn = ipv6OptIn;
    ipv6Input.configRequestsBlock = ipv6BlockRequested || capture.block_ipv6;
    ipv6Input.tunnelHasIpv6 = tunnelHasIpv6;

    const safety::Ipv6Policy ipv6Policy = safety::decideIpv6Policy(ipv6Input);

    if (ipv6Policy.blockIPv6) {
        // Ядро не настраивает IPv6 в интерфейсе, и маршруты IPv6 не
        // применяются: они остались бы в обход туннеля.
        capture.block_ipv6 = true;
    }

    if (killSwitch) {
        // Исходящий IPv6 блокируется на уровне системы: иначе он ушёл бы
        // в обход туннеля по обычному интерфейсу.
        killSwitch->setIpv6Blocked(ipv6Policy.blockIPv6);
    }

    impl_->setup.reset(new openvpn::TunMac::Setup());
    openvpn::TunMac::Setup::Config config;
    config.iface_name.clear();
    config.layer = openvpn::Layer(openvpn::Layer::OSI_LAYER_3);

    std::ostringstream log;
    int fd = -1;
    try {
        fd = impl_->setup->establish(capture, &config, nullptr, log);
    } catch (const std::exception& e) {
        if (error) {
            *error = std::string("не удалось настроить тун-интерфейс: ") + e.what();
        }
        impl_->setup.reset();
        return -1;
    }

    if (fd < 0) {
        if (error) {
            *error = "не удалось настроить тун-интерфейс";
        }
        impl_->setup.reset();
        return -1;
    }

    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->ifaceName = config.iface_name;
    }

    try {
        if (hasDns && dnsSettings.redirectAll) {
            std::string dnsError;
            if (!macdns::apply(dnsSettings, &dnsError)) {
                // Критичная настройка не применена: соединение не должно
                // выглядеть успешным. Маршруты и адреса убираем, DNS не трогаем.
                std::ostringstream cleanup;
                impl_->setup->destroy(cleanup);
                impl_->setup.reset();
                ::close(fd);
                if (error) {
                    *error = "не удалось применить DNS туннеля: " + dnsError;
                }
                return -1;
            }

            // Проверка: адреса должны действительно применяться системой.
            //
            // Если слот DNS забрал другой клиент OpenVPN, ZAE не борется за
            // него: адреса DNS туннеля системно не применяются, запросы
            // разрешает системный резолвер. Это не поломка подключения,
            // поэтому соединение остаётся рабочим.
            const std::vector<std::string> effective = macdns::effectiveServers();
            if (macdns::conflictDetected()) {
                // Конфликт зафиксирован модулем DNS: он уже сообщил о нём в
                // журнал и в диагностику.
            } else if (effective.empty() || effective.front() != dnsSettings.servers.front()) {
                std::string restoreError;
                macdns::restore(&restoreError);
                std::ostringstream cleanup;
                impl_->setup->destroy(cleanup);
                impl_->setup.reset();
                ::close(fd);
                if (error) {
                    *error = "система не приняла адреса DNS туннеля";
                }
                return -1;
            }

            // Слот DNS может принадлежать постороннему клиенту OpenVPN: в этом
            // случае ZAE уступил слот и системные настройки не менялись. Это
            // различие важно для диагностики: туннель работает, но имена
            // разрешает системный резолвер.
            const bool conflict = macdns::conflictDetected();
            {
                std::lock_guard<std::mutex> lock(impl_->mutex);
                impl_->dnsApplied = !conflict;
                impl_->dnsDescription = macdns::describe();
                impl_->dnsState = conflict ? "conflict" : "applied";
            }
        } else if (hasDns) {
            std::lock_guard<std::mutex> lock(impl_->mutex);
            impl_->dnsDescription = "split-DNS: системные настройки не изменялись";
            impl_->dnsState = "split";
        } else {
            std::lock_guard<std::mutex> lock(impl_->mutex);
            impl_->dnsDescription = "сервер не прислал адреса DNS";
            impl_->dnsState = "none";
        }
    } catch (const std::exception& e) {
        // Ошибка при применении DNS не должна выходить в ядро: ядро
        // воспринимает исключение как аварийное завершение процесса.
        // Туннель снимается, соединение отклоняется с понятной причиной.
        std::ostringstream cleanup;
        if (impl_->setup) {
            impl_->setup->destroy(cleanup);
            impl_->setup.reset();
        }
        ::close(fd);
        if (error) {
            *error = std::string("не удалось применить DNS туннеля: ") + e.what();
        }
        return -1;
    }

    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->dnsServers = dnsSettings.servers;
    }

    return fd;
}

void MacTunAdapter::setSessionId(const std::string& sessionId) {
    if (!impl_) {
        return;
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->sessionId = sessionId;
}

void MacTunAdapter::setIpv6OptIn(bool allowed) {
    if (!impl_) {
        return;
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->ipv6OptIn = allowed;
}

void MacTunAdapter::setIpv6BlockRequested(bool requested) {
    if (!impl_) {
        return;
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->ipv6BlockRequested = requested;
}

void MacTunAdapter::setKillSwitch(std::shared_ptr<macpf::KillSwitch> killSwitch) {
    if (!impl_) {
        return;
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->killSwitch = std::move(killSwitch);
}

void MacTunAdapter::teardown() noexcept {
    if (!impl_) {
        return;
    }

    // Порядок важен: сначала снимается туннель, потом возвращаются
    // исходные настройки DNS. Никаких действий с чужим состоянием ZAE не
    // выполняет: служебные ключи «OpenVPNConnectOrig*» принадлежат другим
    // клиентам OpenVPN, и их удаление сломало бы чужую работу.
    if (impl_->setup) {
        std::ostringstream cleanup;
        impl_->setup->destroy(cleanup);
        impl_->setup.reset();
    }

    bool dnsApplied = false;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        dnsApplied = impl_->dnsApplied;
        impl_->dnsApplied = false;
    }
    if (dnsApplied) {
        std::string restoreError;
        if (!macdns::restore(&restoreError)) {
            std::cerr << "ZaeMacDNS: не удалось восстановить DNS: " << restoreError << '\n';
        }
    }

    // Последняя страховка: если система всё же осталась без рабочего
    // DNS, адреса возвращаются немедленно. Проверка выполняется только
    // тогда, когда ZAE сам менял настройки DNS, и не трогает конфигурацию,
    // принадлежащую другому клиенту.
    std::string functionalError;
    if (!macdns::ensureFunctional(&functionalError)) {
        std::cerr << "ZaeMacDNS: система осталась без рабочего DNS: " << functionalError << '\n';
    }
}

std::string MacTunAdapter::describe() const {
    if (!impl_) {
        return std::string();
    }
    std::string result;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        result = impl_->ifaceName.empty() ? std::string("utun") : impl_->ifaceName;
        result += ", DNS: " + impl_->dnsDescription;
    }
    return result;
}

PlatformTunnelState MacTunAdapter::platformState() const {
    PlatformTunnelState state;
    if (!impl_) {
        return state;
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    state.interfaceName = impl_->ifaceName;
    state.dnsState = impl_->dnsState;
    state.dnsServers = impl_->dnsServers;
    state.routeWarnings = impl_->routeWarnings;
    return state;
}

} // namespace zae::core

#else // !__APPLE__

#include <string>

namespace zae::core {

MacTunAdapter::MacTunAdapter()
    : impl_(nullptr) {
}

MacTunAdapter::~MacTunAdapter() = default;

int MacTunAdapter::establishConfig(openvpn::TunBuilderCapture& capture, std::string* error) {
    (void)capture;
    if (error) {
        *error = "сетевой адаптер доступен только на macOS";
    }
    return -1;
}

void MacTunAdapter::teardown() noexcept {
}

std::string MacTunAdapter::describe() const {
    return std::string();
}

PlatformTunnelState MacTunAdapter::platformState() const {
    return {};
}

} // namespace zae::core

#endif // __APPLE__
