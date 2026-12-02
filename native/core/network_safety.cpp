#include "zae/core/network_safety.hpp"

#include <algorithm>
#include <sstream>

namespace zae::core {
namespace safety {
namespace {

/// Убирает повторы адресов, сохраняя порядок.
std::vector<std::string> uniqueServers(const std::vector<std::string>& servers) {
    std::vector<std::string> result;
    result.reserve(servers.size());
    for (const auto& server : servers) {
        if (server.empty()) {
            continue;
        }
        if (std::find(result.begin(), result.end(), server) != result.end()) {
            continue;
        }
        result.push_back(server);
    }
    return result;
}

} // namespace

DnsLeakDecision decideDnsLeak(const DnsLeakInput& input) {
    DnsLeakDecision decision;

    // Защита выключена: система работает как обычно, ничего не блокируем.
    if (!input.protectionEnabled) {
        decision.resolvers = uniqueServers(input.systemResolvers);
        decision.restoreSystemDns = true;
        decision.reason = "защита от утечек DNS выключена: используется системный резолвер";
        return decision;
    }

    switch (input.tunnel) {
    case TunnelHealth::Connecting:
        // Во время установления соединения системный DNS необходим: без
        // него не разрешается адрес сервера VPN.
        decision.resolvers = uniqueServers(input.systemResolvers);
        decision.reason = "туннель поднимается: системный DNS нужен для разрешения адреса сервера";
        return decision;

    case TunnelHealth::Up: {
        if (input.foreignSlot) {
            // Слот DNS держит другой клиент OpenVPN. ZAE не борется за слот:
            // чужая конфигурация остаётся нетронутой.
            decision.resolvers = uniqueServers(input.systemResolvers);
            decision.reason = "слот DNS занят другим клиентом OpenVPN: адреса туннеля не применяются";
            return decision;
        }

        if (input.tunnelResolvers.empty()) {
            // Сервер не прислал адреса DNS: направлять запросы в туннель
            // некуда. Система остаётся работоспособной, но утечку DNS
            // исключить нельзя — это видно в диагностике.
            decision.resolvers = uniqueServers(input.systemResolvers);
            decision.reason = "сервер не прислал адреса DNS: запросы разрешает системный резолвер";
            return decision;
        }

        // Туннель работает: в системе остаются только адреса туннеля.
        // Запасные резолверы не добавляются: иначе запросы ушли бы в
        // обход туннеля.
        decision.resolvers = uniqueServers(input.tunnelResolvers);
        decision.leakProtected = true;
        decision.reason = "DNS направлен через туннель: системные резолверы не используются";
        return decision;
    }

    case TunnelHealth::Lost:
        // Туннель потерян: запросы не должны уходить в обход туннеля.
        // Адреса туннеля остаются в системе, а исходящий DNS блокируется.
        decision.resolvers = uniqueServers(input.tunnelResolvers);
        decision.blockOutgoingDns = true;
        decision.leakProtected = true;
        decision.reason = "туннель потерян: исходящие DNS-запросы блокируются";
        return decision;

    case TunnelHealth::Down:
        break;
    }

    // Туннель не поднялся (попытка подключения не удалась). Системный DNS
    // возвращается: после неудачного подключения машина обязана остаться
    // работоспособной.
    decision.resolvers = uniqueServers(input.systemResolvers);
    decision.restoreSystemDns = true;
    decision.reason = "туннель не поднялся: системный DNS восстановлен";
    return decision;
}

KillSwitchDecision decideKillSwitch(const KillSwitchInput& input) {
    KillSwitchDecision decision;
    decision.endpointHost = input.endpointHost;
    decision.endpointPort = input.endpointPort;

    // Сессии нет: блокировать нечего, правила снимаются.
    if (!input.armed) {
        decision.removeRules = true;
        decision.reason = "сессия отсутствует: блокировка не применяется";
        return decision;
    }

    // Пользователь выключил kill switch.
    if (!input.protectionEnabled) {
        decision.removeRules = true;
        decision.reason = "kill switch выключен пользователем: блокировка не применяется";
        return decision;
    }

    // Туннель работает: это восстановление соединения, блокировка снимается.
    if (input.tunnel == TunnelHealth::Up) {
        decision.removeRules = true;
        decision.reason = "туннель работает: блокировка снята";
        return decision;
    }

    // Блокировка включается только после того, как туннель работал: до
    // первого подключения блокировать нечего, а во время установления
    // соединения блокировка помешала бы подключению.
    if (!input.engaged && input.tunnel != TunnelHealth::Lost) {
        decision.removeRules = true;
        decision.reason = "туннель ещё не работал: блокировка не применяется";
        return decision;
    }

    decision.blockTraffic = true;
    decision.blockDns = true;
    decision.allowEndpoint = input.endpointKnown && !input.endpointHost.empty();
    decision.reason = "туннель потерян: трафик заблокирован до восстановления соединения";
    return decision;
}

Ipv6Policy decideIpv6Policy(const Ipv6PolicyInput& input) {
    Ipv6Policy policy;

    // Профиль явно требует блокировки IPv6.
    if (input.configRequestsBlock) {
        policy.blockIPv6 = true;
        policy.mode = input.fullTunnel ? Ipv6Mode::Reject : Ipv6Mode::Deny;
        policy.reason = "профиль требует блокировки IPv6 (block-ipv6)";
        return policy;
    }

    // Пользователь не включал IPv6 явно: блокируем в обоих режимах.
    if (!input.userOptIn) {
        policy.blockIPv6 = true;
        policy.mode = input.fullTunnel ? Ipv6Mode::Reject : Ipv6Mode::Deny;
        policy.reason = input.fullTunnel
                            ? "full-tunnel: IPv6 заблокирован по умолчанию"
                            : "split-tunnel: IPv6 разрешён только с явным opt-in";
        return policy;
    }

    // Пользователь включил IPv6, но туннель не получил адреса или маршруты
    // IPv6: направлять трафик некуда, а пропускать его в обход туннеля
    // нельзя.
    if (!input.tunnelHasIpv6) {
        policy.blockIPv6 = true;
        policy.mode = input.fullTunnel ? Ipv6Mode::Reject : Ipv6Mode::Deny;
        policy.reason = input.fullTunnel
                            ? "туннель не получил IPv6: трафик остаётся заблокированным"
                            : "туннель не получил маршруты IPv6: трафик остаётся заблокированным";
        return policy;
    }

    policy.blockIPv6 = false;
    policy.mode = Ipv6Mode::Allow;
    policy.allowTunnelIPv6 = true;
    policy.reason = "IPv6 разрешён пользователем и поддерживается туннелем";
    return policy;
}

std::string buildPfRules(const PfRulesInput& input) {
    std::ostringstream rules;

    rules << "# ZAE: правила сетевой защиты.\n";
    rules << "# Правила применяются сверху вниз, действует последнее подошедшее.\n";

    if (input.blockDns) {
        rules << "block out proto { tcp udp } to port 53\n";
    }

    if (input.blockIpv6) {
        rules << "block out proto ipv6\n";
    }

    if (input.blockTraffic) {
        rules << "block out all\n";
    }

    // Разрешение трафика к серверу VPN идёт последним: правило перебивает
    // запреты выше, и туннель может восстановиться.
    if (input.allowEndpoint && !input.endpointHost.empty()) {
        const std::string port = std::to_string(input.endpointPort);
        rules << "pass out proto tcp to " << input.endpointHost << " port " << port << "\n";
        rules << "pass out proto udp to " << input.endpointHost << " port " << port << "\n";
    }

    return rules.str();
}

} // namespace safety
} // namespace zae::core
