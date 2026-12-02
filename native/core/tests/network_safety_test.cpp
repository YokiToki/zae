// Тесты сетевых гарантий: защита от утечек DNS, kill switch и политика
// IPv6.
//
// Проверяется чистая логика решений (zae/core/network_safety.hpp) и
// контроллер kill switch с подставным платформенным слоем: тест не
// требует прав root и не меняет состояние системы.
//
// Сценарии проверки повторяют требования спецификации
// openspec/changes/m4-platform-ux/specs/network-safety-guards/spec.md.

#include "zae/core/config_validator.hpp"
#include "zae/core/mac_kill_switch.hpp"
#include "zae/core/network_safety.hpp"

#include <filesystem>
#include <fstream>
#include <iostream>
#include <memory>
#include <string>
#include <vector>

namespace {

int failures = 0;
int checks = 0;

/// Проверяет условие и печатает результат.
void check(bool condition, const std::string& what) {
    ++checks;
    if (condition) {
        std::cout << "  OK   " << what << std::endl;
    } else {
        std::cout << "  FAIL " << what << std::endl;
        ++failures;
    }
}

/// Подставной платформенный слой pf: только запоминает вызовы.
class FakePfBackend final : public zae::core::macpf::PfBackend {
  public:
    /// Применённые правила (последние).
    std::string rules;

    /// Правила якоря очищены.
    bool cleared = false;

    /// Число вызовов применения правил.
    int applyCount = 0;

    /// Число вызовов очистки якоря.
    int clearCount = 0;

    /// Ошибка, которую возвращает подставной слой.
    bool failNext = false;

    bool applyRules(const std::string& /*anchor*/, const std::string& newRules,
                    std::string* error) override {
        if (failNext) {
            if (error) {
                *error = "подставной слой отказал";
            }
            return false;
        }
        ++applyCount;
        rules = newRules;
        cleared = false;
        return true;
    }

    bool clearRules(const std::string& /*anchor*/, std::string* /*error*/) override {
        ++clearCount;
        rules.clear();
        cleared = true;
        return true;
    }

    bool available(std::string* /*error*/) const override {
        return true;
    }
};

/// Проверяет, что список содержит адрес.
bool contains(const std::vector<std::string>& servers, const std::string& server) {
    for (const auto& value : servers) {
        if (value == server) {
            return true;
        }
    }
    return false;
}

// --- Политика DNS ------------------------------------------------------------

void testDnsLeakPolicy() {
    std::cout << "Политика защиты от утечек DNS" << std::endl;

    // Туннель работает: в системе остаются только адреса туннеля.
    {
        zae::core::safety::DnsLeakInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Up;
        input.tunnelResolvers = {"10.8.0.1"};
        input.systemResolvers = {"192.168.0.1", "1.1.1.1"};
        input.protectionEnabled = true;

        const auto decision = zae::core::safety::decideDnsLeak(input);
        check(decision.resolvers.size() == 1 && decision.resolvers.front() == "10.8.0.1",
              "при активном туннеле в системе только адреса туннеля");
        check(!contains(decision.resolvers, "192.168.0.1"),
              "локальный резолвер не попадает в систему при активном туннеле");
        check(decision.leakProtected, "утечка DNS исключена при активном туннеле");
        check(!decision.blockOutgoingDns, "при активном туннеле DNS не блокируется");
    }

    // Туннель потерян: исходящие DNS-запросы блокируются.
    {
        zae::core::safety::DnsLeakInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Lost;
        input.tunnelResolvers = {"10.8.0.1"};
        input.systemResolvers = {"192.168.0.1"};
        input.protectionEnabled = true;

        const auto decision = zae::core::safety::decideDnsLeak(input);
        check(decision.blockOutgoingDns, "при потере туннеля исходящие DNS-запросы блокируются");
        check(!contains(decision.resolvers, "192.168.0.1"),
              "при потере туннеля локальный резолвер не используется");
        check(decision.leakProtected, "утечка DNS исключена при потере туннеля");
    }

    // Туннель не поднялся: системный DNS возвращается, машина остаётся
    // работоспособной.
    {
        zae::core::safety::DnsLeakInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Down;
        input.systemResolvers = {"192.168.0.1"};
        input.protectionEnabled = true;

        const auto decision = zae::core::safety::decideDnsLeak(input);
        check(decision.restoreSystemDns, "после неудачного подключения системный DNS восстановлен");
        check(contains(decision.resolvers, "192.168.0.1"),
              "после неудачного подключения в системе есть рабочий резолвер");
        check(!decision.blockOutgoingDns,
              "после неудачного подключения DNS не блокируется");
    }

    // Подключение устанавливается: системный DNS нужен для адреса сервера.
    {
        zae::core::safety::DnsLeakInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Connecting;
        input.systemResolvers = {"192.168.0.1"};
        input.protectionEnabled = true;

        const auto decision = zae::core::safety::decideDnsLeak(input);
        check(contains(decision.resolvers, "192.168.0.1"),
              "во время подключения системный DNS сохраняется");
        check(!decision.blockOutgoingDns, "во время подключения DNS не блокируется");
    }

    // Слот DNS занят другим клиентом: ZAE не борется за слот.
    {
        zae::core::safety::DnsLeakInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Up;
        input.tunnelResolvers = {"10.8.0.1"};
        input.systemResolvers = {"192.168.0.1"};
        input.foreignSlot = true;
        input.protectionEnabled = true;

        const auto decision = zae::core::safety::decideDnsLeak(input);
        check(contains(decision.resolvers, "192.168.0.1"),
              "при конфликте слота DNS чужая конфигурация не изменяется");
        check(!decision.leakProtected, "при конфликте слота утечка не исключена (конфликт виден)");
    }

    // Защита выключена: система работает как обычно.
    {
        zae::core::safety::DnsLeakInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Up;
        input.tunnelResolvers = {"10.8.0.1"};
        input.systemResolvers = {"192.168.0.1"};
        input.protectionEnabled = false;

        const auto decision = zae::core::safety::decideDnsLeak(input);
        check(contains(decision.resolvers, "192.168.0.1"),
              "при выключенной защите используется системный резолвер");
        check(!decision.blockOutgoingDns, "при выключенной защите DNS не блокируется");
    }
}

// --- Kill switch -------------------------------------------------------------

void testKillSwitchPolicy() {
    std::cout << "Политика kill switch" << std::endl;

    // Туннель работает: блокировки нет.
    {
        zae::core::safety::KillSwitchInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Up;
        input.armed = true;
        input.engaged = true;
        input.endpointHost = "203.0.113.10";
        input.endpointPort = 1194;
        input.endpointKnown = true;

        const auto decision = zae::core::safety::decideKillSwitch(input);
        check(!decision.blockTraffic, "при работающем туннеле трафик не блокируется");
        check(decision.removeRules, "при работающем туннеле правила снимаются");
    }

    // Туннель потерян: трафик блокируется, сервер VPN остаётся доступен.
    {
        zae::core::safety::KillSwitchInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Lost;
        input.armed = true;
        input.engaged = true;
        input.endpointHost = "203.0.113.10";
        input.endpointPort = 1194;
        input.endpointKnown = true;

        const auto decision = zae::core::safety::decideKillSwitch(input);
        check(decision.blockTraffic, "при потере туннеля трафик блокируется");
        check(decision.blockDns, "при потере туннеля DNS блокируется");
        check(decision.allowEndpoint, "при потере туннеля трафик к серверу VPN разрешён");
    }

    // Первое подключение: блокировать нечего.
    {
        zae::core::safety::KillSwitchInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Connecting;
        input.armed = true;
        input.engaged = false;

        const auto decision = zae::core::safety::decideKillSwitch(input);
        check(!decision.blockTraffic, "до первого подключения блокировка не применяется");
        check(decision.removeRules, "до первого подключения правила снимаются");
    }

    // Сессии нет: блокировки нет.
    {
        zae::core::safety::KillSwitchInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Down;
        input.armed = false;

        const auto decision = zae::core::safety::decideKillSwitch(input);
        check(!decision.blockTraffic, "без сессии блокировка не применяется");
    }

    // Пользователь выключил kill switch.
    {
        zae::core::safety::KillSwitchInput input;
        input.tunnel = zae::core::safety::TunnelHealth::Lost;
        input.armed = true;
        input.engaged = true;
        input.protectionEnabled = false;

        const auto decision = zae::core::safety::decideKillSwitch(input);
        check(!decision.blockTraffic, "при выключенном kill switch блокировки нет");
    }

    // Правила pf: запреты идут до разрешения трафика к серверу.
    {
        zae::core::safety::PfRulesInput input;
        input.blockTraffic = true;
        input.blockDns = true;
        input.allowEndpoint = true;
        input.endpointHost = "203.0.113.10";
        input.endpointPort = 1194;

        const std::string rules = zae::core::safety::buildPfRules(input);
        const auto blockPos = rules.find("block out all");
        const auto dnsPos = rules.find("port 53");
        const auto passPos = rules.find("pass out");

        check(blockPos != std::string::npos, "правила pf блокируют исходящий трафик");
        check(dnsPos != std::string::npos, "правила pf блокируют исходящий DNS");
        check(passPos != std::string::npos, "правила pf разрешают трафик к серверу VPN");
        check(passPos > blockPos && passPos > dnsPos,
              "разрешение сервера VPN идёт после запретов (в pf действует последнее правило)");
        check(rules.find("203.0.113.10") != std::string::npos,
              "правила pf содержат адрес сервера VPN");
    }
}

/// Проверяет контроллер kill switch: переходы состояния и восстановление
/// после аварийного завершения.
void testKillSwitchController() {
    std::cout << "Контроллер kill switch" << std::endl;

    const auto statePath = std::filesystem::temp_directory_path() / "zae-killswitch-test.state";
    std::filesystem::remove(statePath);

    auto backend = std::make_shared<FakePfBackend>();
    zae::core::macpf::KillSwitch killSwitch(backend, "zae", statePath.string());

    // Сессия armed: правила применяются, но блокировки ещё нет.
    killSwitch.arm("session-1", "203.0.113.10", 1194);
    check(killSwitch.armed(), "защита включена для сессии");
    check(!killSwitch.blocked(), "после включения защиты блокировки ещё нет");
    check(backend->cleared, "при включении защиты блокирующих правил ещё нет");

    // Потеря туннеля: блокировка включается, правила содержат запрет.
    killSwitch.setTunnelHealth(zae::core::safety::TunnelHealth::Lost, "туннель потерян");
    check(killSwitch.blocked(), "при потере туннеля блокировка включена");
    check(backend->rules.find("block out all") != std::string::npos,
          "в правилах есть запрет исходящего трафика");
    check(backend->rules.find("203.0.113.10") != std::string::npos,
          "в правилах есть разрешение трафика к серверу VPN");

    // Восстановление туннеля: блокировка снимается.
    killSwitch.setTunnelHealth(zae::core::safety::TunnelHealth::Up, "туннель работает");
    check(!killSwitch.blocked(), "после восстановления туннеля блокировка снята");
    check(backend->cleared, "правила сняты после восстановления туннеля");

    // Аварийное завершение: новый экземпляр восстанавливает блокировку.
    killSwitch.setTunnelHealth(zae::core::safety::TunnelHealth::Lost, "туннель потерян");
    check(killSwitch.blocked(), "перед аварией блокировка включена");

    auto secondBackend = std::make_shared<FakePfBackend>();
    zae::core::macpf::KillSwitch restored(secondBackend, "zae", statePath.string());
    std::string error;
    check(restored.restoreFromStateFile(&error), "состояние kill switch восстановлено из файла");
    check(restored.blocked(), "после аварии блокировка остаётся включённой");
    check(secondBackend->rules.find("block out all") != std::string::npos,
          "после аварии запрет трафика применён заново");

    // Пользователь отключился: блокировка снимается.
    restored.reset("отключение по команде пользователя");
    check(!restored.blocked(), "после отключения пользователем блокировка снята");
    check(!std::filesystem::exists(statePath), "файл состояния удалён после снятия блокировки");

    std::filesystem::remove(statePath);
}

// --- Политика IPv6 -----------------------------------------------------------

void testIpv6Policy() {
    std::cout << "Политика IPv6" << std::endl;

    // Full-tunnel без opt-in: IPv6 блокируется.
    {
        zae::core::safety::Ipv6PolicyInput input;
        input.fullTunnel = true;
        input.userOptIn = false;
        input.tunnelHasIpv6 = true;

        const auto policy = zae::core::safety::decideIpv6Policy(input);
        check(policy.blockIPv6, "full-tunnel: IPv6 блокируется по умолчанию");
        check(policy.mode == zae::core::safety::Ipv6Mode::Reject,
              "full-tunnel: используется системная блокировка IPv6");
        check(!policy.allowTunnelIPv6, "full-tunnel: маршрут по умолчанию IPv6 не направляется в туннель");
    }

    // Split-tunnel без opt-in: IPv6 блокируется.
    {
        zae::core::safety::Ipv6PolicyInput input;
        input.fullTunnel = false;
        input.userOptIn = false;
        input.tunnelHasIpv6 = true;

        const auto policy = zae::core::safety::decideIpv6Policy(input);
        check(policy.blockIPv6, "split-tunnel без opt-in: IPv6 блокируется");
        check(policy.mode == zae::core::safety::Ipv6Mode::Deny,
              "split-tunnel: маршруты IPv6 профиля не применяются");
    }

    // Split-tunnel с opt-in: IPv6 разрешён.
    {
        zae::core::safety::Ipv6PolicyInput input;
        input.fullTunnel = false;
        input.userOptIn = true;
        input.tunnelHasIpv6 = true;

        const auto policy = zae::core::safety::decideIpv6Policy(input);
        check(!policy.blockIPv6, "split-tunnel с opt-in: IPv6 разрешён");
        check(policy.allowTunnelIPv6, "split-tunnel с opt-in: маршруты IPv6 применяются");
    }

    // Full-tunnel с opt-in, но туннель не получил IPv6: блокировка остаётся.
    {
        zae::core::safety::Ipv6PolicyInput input;
        input.fullTunnel = true;
        input.userOptIn = true;
        input.tunnelHasIpv6 = false;

        const auto policy = zae::core::safety::decideIpv6Policy(input);
        check(policy.blockIPv6, "opt-in без адресов IPv6 в туннеле: IPv6 остаётся заблокированным");
    }

    // Профиль требует блокировки IPv6: opt-in не помогает.
    {
        zae::core::safety::Ipv6PolicyInput input;
        input.fullTunnel = false;
        input.userOptIn = true;
        input.configRequestsBlock = true;
        input.tunnelHasIpv6 = true;

        const auto policy = zae::core::safety::decideIpv6Policy(input);
        check(policy.blockIPv6, "директива block-ipv6 в профиле блокирует IPv6");
    }
}

/// Проверяет разбор директив профиля: block-ipv6 и zae-ipv6.
void testIpv6Directives() {
    std::cout << "Директивы профиля для IPv6" << std::endl;

    {
        const auto intent = zae::core::parseIpv6Intent("client\nremote 1.2.3.4 1194\n");
        check(!intent.optIn, "без директив IPv6 разрешения нет");
        check(!intent.blockRequested, "без директивы block-ipv6 блокировка не запрошена");
    }

    {
        const auto intent =
            zae::core::parseIpv6Intent("client\nzae-ipv6 allow\nremote 1.2.3.4 1194\n");
        check(intent.optIn, "директива zae-ipv6 allow даёт явное разрешение IPv6");
    }

    {
        const auto intent =
            zae::core::parseIpv6Intent("client\nzae-ipv6 block\nremote 1.2.3.4 1194\n");
        check(!intent.optIn, "директива zae-ipv6 block снимает разрешение IPv6");
    }

    {
        const auto intent = zae::core::parseIpv6Intent("client\nblock-ipv6\n");
        check(intent.blockRequested, "директива block-ipv6 распознана");
    }

    // Директива block-ipv6 разрешена проверкой конфигурации.
    {
        const auto result = zae::core::validateConfig("client\nremote 1.2.3.4 1194\nblock-ipv6\n");
        check(result.valid, "конфигурация с block-ipv6 принимается");
    }

    {
        const auto result =
            zae::core::validateConfig("client\nremote 1.2.3.4 1194\nzae-ipv6 allow\n");
        check(result.valid, "конфигурация с zae-ipv6 принимается");
    }

    // Собственная директива ZAE не должна попасть в ядро: ядро её не
    // понимает и завершает запуск с ошибкой «unused options».
    {
        const std::string normalized = zae::core::normalizeConfig(
            "client\nremote 1.2.3.4 1194\nzae-ipv6 allow\nverb 3\n");
        check(normalized.find("zae-ipv6") == std::string::npos,
              "директива zae-ipv6 удаляется перед передачей ядру");
        check(normalized.find("verb 3") != std::string::npos,
              "остальные директивы при нормализации сохраняются");
    }

    // Маршруты IPv6 разбираются: split-туннель получает их только с
    // явного разрешения.
    {
        const auto plan = zae::core::analyzeRoutes(
            "client\nroute 10.0.0.0 255.0.0.0\nroute-ipv6 2001:db8:: 32\n");
        check(!plan.fullTunnel, "профиль без redirect-gateway не является full-tunnel");
        check(plan.ipv6Requested, "маршрут IPv6 распознан");
        check(plan.ipv6Routes.size() == 1, "маршрут IPv6 сохранён");
    }
}

} // namespace

int main() {
    std::cout << "Тесты сетевых гарантий ZAE" << std::endl;

    testDnsLeakPolicy();
    testKillSwitchPolicy();
    testKillSwitchController();
    testIpv6Policy();
    testIpv6Directives();

    std::cout << "\nПроверок: " << checks << ", отказов: " << failures << std::endl;
    if (failures > 0) {
        std::cout << "ТЕСТ НЕ ПРОЙДЕН" << std::endl;
        return 1;
    }

    std::cout << "ТЕСТ ПРОЙДЕН" << std::endl;
    return 0;
}
