// Тесты сверки состояния сети.
//
// Проверяется главное поведение: после смены сети (переход между Wi-Fi и
// Ethernet, подключение к другой точке доступа) маршруты и DNS туннеля
// восстанавливаются, а если восстановление невозможно — возвращается ошибка
// с понятной причиной.
//
// Тесты не требуют прав root и реальной сети: источник состояния,
// платформенный слой маршрутов и платформенный слой DNS заменены
// подставными реализациями, которые работают в памяти.

#include "zae/core/network_state_reconciler.hpp"

#include "zae/core/dns_manager.hpp"
#include "zae/core/route_manager.hpp"

#include <algorithm>
#include <iostream>
#include <memory>
#include <set>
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

/// Подставной источник состояния сети: отдаёт заранее заданный снимок.
class FakeProvider final : public zae::core::NetworkStateProvider {
  public:
    /// Снимок, который отдаёт источник.
    zae::core::NetworkStateSnapshot snapshot;

    /// Счётчик обращений к источнику.
    int captureCount = 0;

    /// Признак того, что снимок снять не удалось.
    bool failCapture = false;

    bool capture(zae::core::NetworkStateSnapshot* out, std::string* error) override {
        ++captureCount;
        if (failCapture) {
            if (error) {
                *error = "состояние сети недоступно";
            }
            return false;
        }
        *out = snapshot;
        return true;
    }
};

/// Подставной платформенный слой маршрутов: только ведёт учёт.
class FakeRouteApplier final : public zae::core::RouteApplier {
  public:
    /// Применённые маршруты в виде префиксов.
    std::set<std::string> applied;

    /// Снятые маршруты в виде префиксов.
    std::set<std::string> removed;

    bool applyRoute(const zae::core::RouteClaim& route, std::string* error) override {
        (void)error;
        applied.insert(route.prefix);
        return true;
    }

    bool removeRoute(const zae::core::RouteClaim& route, std::string* error) override {
        (void)error;
        applied.erase(route.prefix);
        removed.insert(route.prefix);
        return true;
    }
};

/// Подставной платформенный слой DNS: только ведёт учёт.
class FakeDnsBackend final : public zae::core::DnsBackend {
  public:
    /// Текущие системные адреса DNS.
    std::vector<std::string> servers{"10.0.0.1"};

    /// Признак того, что слот DNS держит посторонний клиент.
    bool foreign = false;

    /// Счётчик записей в систему.
    int writeCount = 0;

    bool readServers(std::vector<std::string>* out, std::string* error) override {
        (void)error;
        *out = servers;
        return true;
    }

    bool writeServers(const std::vector<std::string>& value, std::string* error) override {
        (void)error;
        ++writeCount;
        servers = value;
        return true;
    }

    bool foreignOwnerDetected(std::string* error) override {
        (void)error;
        return foreign;
    }
};

/// Собирает снимок сети.
///
/// primaryInterface — основной интерфейс сети, defaultInterface — интерфейс
/// маршрута по умолчанию, tunnelInterface — интерфейс туннеля (может быть
/// пустым, если туннеля в системе нет).
zae::core::NetworkStateSnapshot makeSnapshot(const std::string& primaryInterface,
                                              const std::string& defaultInterface,
                                              const std::string& tunnelInterface,
                                              const std::vector<std::pair<std::string, std::string>>& routes,
                                              const std::vector<std::string>& dns) {
    zae::core::NetworkStateSnapshot snapshot;
    snapshot.valid = true;
    snapshot.primaryInterface = primaryInterface;
    snapshot.defaultRouteInterface = defaultInterface;
    snapshot.defaultRouteGateway = "192.168.0.1";
    snapshot.defaultRouteValid = true;
    snapshot.routes = routes;
    snapshot.dnsServers = dns;
    snapshot.interfaces = {primaryInterface};
    if (!tunnelInterface.empty()) {
        snapshot.interfaces.push_back(tunnelInterface);
    }
    return snapshot;
}

// --- Проверка восстановления после смены сети ------------------------------

/// Смена сети сбрасывает маршруты и DNS туннеля: их надо поставить заново.
void testReconcileAfterNetworkChange() {
    std::cout << "Смена сети: маршруты и DNS восстанавливаются" << std::endl;

    auto provider = std::make_shared<FakeProvider>();
    auto applier = std::make_shared<FakeRouteApplier>();
    auto dnsBackend = std::make_shared<FakeDnsBackend>();

    auto routes = std::make_shared<zae::core::RouteManager>(applier);
    auto dns = std::make_shared<zae::core::DnsManager>(dnsBackend);

    // Менеджер сессий регистрирует туннель в учёте маршрутов.
    routes->registerSession({"session-0", "рабочий сервер"});

    zae::core::NetworkStateReconciler reconciler(provider, routes, dns);

    zae::core::DesiredTunnelState desired;
    desired.sessionId = "session-0";
    desired.sessionName = "рабочий сервер";
    desired.fullTunnel = true;
    desired.interfaceName = "utun3";
    desired.dnsServers = {"10.8.0.1"};
    desired.ownsSystemDns = true;
    reconciler.setDesiredState(desired);

    // До смены сети туннель на месте: маршрут по умолчанию висит на
    // интерфейсе туннеля, DNS соответствует.
    provider->snapshot = makeSnapshot("en0", "utun3", "utun3", {{"default", "utun3"}}, {"10.8.0.1"});

    const auto before = reconciler.compare(provider->snapshot);
    check(before.ok, "до смены сети состояние согласовано");
    check(before.action == zae::core::ReconcileAction::None,
          "до смены сети ничего пересоздавать не нужно");

    // Смена сети: интерфейс туннеля остался, но его маршруты пропали из
    // таблицы маршрутизации, DNS сброшен на адрес провайдера.
    provider->snapshot = makeSnapshot("en1", "en1", "utun3", {{"default", "en1"}}, {"192.168.0.1"});

    const auto decision = reconciler.compare(provider->snapshot);
    check(decision.ok, "решение о сверке не содержит ошибки");
    check(decision.action == zae::core::ReconcileAction::ReapplyAll,
          "после смены сети требуется восстановить и маршруты, и DNS");
    check(!decision.reason.empty(), "решение содержит понятное пояснение");

    const auto report = reconciler.reconcile(provider->snapshot);
    check(report.ok, "сверка выполнена без ошибки");
    check(report.action == zae::core::ReconcileAction::ReapplyAll,
          "сверка пересоздала маршруты и DNS");
    check(applier->applied.count("default") == 1, "маршрут по умолчанию пересоздан");
    check(dnsBackend->writeCount > 0, "DNS туннеля применён заново");
    check(dnsBackend->servers == std::vector<std::string>{"10.8.0.1"},
          "в системе стоят адреса DNS туннеля");
}

// --- Проверка понятной ошибки при потере туннеля ----------------------------

/// Если интерфейс туннеля исчез, восстановиться нельзя: об этом нужно
/// сообщить понятно, а не молча.
void testMissingTunnelInterface() {
    std::cout << "Исчезнувший интерфейс туннеля: понятная ошибка" << std::endl;

    auto provider = std::make_shared<FakeProvider>();
    auto applier = std::make_shared<FakeRouteApplier>();
    auto dnsBackend = std::make_shared<FakeDnsBackend>();

    auto routes = std::make_shared<zae::core::RouteManager>(applier);
    auto dns = std::make_shared<zae::core::DnsManager>(dnsBackend);
    routes->registerSession({"session-1", "рабочий сервер"});

    zae::core::NetworkStateReconciler reconciler(provider, routes, dns);

    zae::core::DesiredTunnelState desired;
    desired.sessionId = "session-1";
    desired.sessionName = "рабочий сервер";
    desired.interfaceName = "utun5";
    desired.dnsServers = {"10.8.0.1"};
    desired.ownsSystemDns = true;
    reconciler.setDesiredState(desired);

    // Смена сети, при которой туннель не поднялся: интерфейса utun5 в
    // системе нет.
    provider->snapshot = makeSnapshot("en1", "en1", "", {{"default", "en1"}}, {"192.168.0.1"});

    const auto decision = reconciler.compare(provider->snapshot);
    check(!decision.ok, "сверка сообщает об ошибке");
    check(decision.action == zae::core::ReconcileAction::Failed,
          "решение означает невозможность восстановления");
    check(decision.reason.find("utun5") != std::string::npos,
          "причина называет интерфейс туннеля");
    check(decision.reason.find("рабочий сервер") != std::string::npos,
          "причина называет соединение");

    const auto report = reconciler.reconcile(provider->snapshot);
    check(!report.ok, "сверка не пытается чинить несуществующий туннель");
    check(applier->applied.empty(), "маршруты не применяются, туннеля нет");
}

// --- Проверка конфликта DNS с посторонним клиентом --------------------------

/// Чужой клиент в слоте DNS — это конфликт, а не поломка: его настройки не
/// трогаются, а туннель продолжает работать.
void testForeignDnsOwnerIsNotTouched() {
    std::cout << "Посторонний клиент в слоте DNS: настройки не трогаются" << std::endl;

    auto provider = std::make_shared<FakeProvider>();
    auto applier = std::make_shared<FakeRouteApplier>();
    auto dnsBackend = std::make_shared<FakeDnsBackend>();

    dnsBackend->foreign = true;
    dnsBackend->servers = {"192.168.0.53"};

    auto routes = std::make_shared<zae::core::RouteManager>(applier);
    auto dns = std::make_shared<zae::core::DnsManager>(dnsBackend);
    routes->registerSession({"session-0", "рабочий сервер"});

    zae::core::NetworkStateReconciler reconciler(provider, routes, dns);

    zae::core::DesiredTunnelState desired;
    desired.sessionId = "session-0";
    desired.sessionName = "рабочий сервер";
    desired.interfaceName = "utun3";
    desired.dnsServers = {"10.8.0.1"};
    desired.ownsSystemDns = true;
    reconciler.setDesiredState(desired);

    provider->snapshot = makeSnapshot("en1", "utun3", "utun3", {{"default", "utun3"}}, {"192.168.0.53"});

    const auto report = reconciler.reconcile(provider->snapshot);
    check(report.dnsConflict, "конфликт DNS отмечен в отчёте");
    check(dnsBackend->writeCount == 0, "чужие адреса DNS не перезаписаны");
    check(dnsBackend->servers == std::vector<std::string>{"192.168.0.53"},
          "в системе остались чужие адреса DNS");
}

// --- Проверка конфликта маршрутов с другим туннелем -------------------------

/// Маршрут, занятый другим туннелем, не отбирается: конфликт попадает в
/// отчёт, а чужой туннель продолжает работать.
void testRouteConflictWithOtherTunnel() {
    std::cout << "Маршрут занят другим туннелем: чужой маршрут не трогаем" << std::endl;

    auto provider = std::make_shared<FakeProvider>();
    auto applier = std::make_shared<FakeRouteApplier>();
    auto dnsBackend = std::make_shared<FakeDnsBackend>();

    auto routes = std::make_shared<zae::core::RouteManager>(applier);
    auto dns = std::make_shared<zae::core::DnsManager>(dnsBackend);

    // Первый туннель держит маршрут по умолчанию.
    routes->registerSession({"session-0", "первый сервер"});
    zae::core::RouteClaim defaultRoute;
    defaultRoute.prefix = "default";
    defaultRoute.defaultRoute = true;
    defaultRoute.subnet = zae::core::Subnet{0, 0};
    zae::core::RouteOpResult claim;
    routes->addRoute("session-0", defaultRoute, &claim);
    check(claim.ok, "маршрут по умолчанию заявлен первым туннелем");

    // Второй туннель тоже хочет маршрут по умолчанию: он занят.
    routes->registerSession({"session-1", "второй сервер"});

    zae::core::NetworkStateReconciler reconciler(provider, routes, dns);

    zae::core::DesiredTunnelState desired;
    desired.sessionId = "session-1";
    desired.sessionName = "второй сервер";
    desired.fullTunnel = true;
    desired.interfaceName = "utun4";
    reconciler.setDesiredState(desired);

    provider->snapshot = makeSnapshot("en1", "en1", "utun4", {{"default", "en1"}}, {"192.168.0.1"});

    const auto report = reconciler.reconcile(provider->snapshot);
    check(report.ok, "сверка не считает чужой маршрут поломкой");
    check(!report.routeConflicts.empty(), "конфликт маршрутов попал в отчёт");
    if (!report.routeConflicts.empty()) {
        check(!report.routeConflicts.front().reason.empty(),
              "конфликт маршрутов описан понятно");
    }
    check(routes->hasDefaultRoute("session-0"),
          "маршрут первого туннеля остался за ним");
    check(!routes->hasDefaultRoute("session-1"),
          "второй туннель не забрал чужой маршрут по умолчанию");
}

// --- Проверка обнаружения смены сети ---------------------------------------

/// Наблюдатель замечает смену сети и сообщает о ней обработчику.
void testNetworkChangeWatcher() {
    std::cout << "Наблюдатель за сменой сети" << std::endl;

    auto provider = std::make_shared<FakeProvider>();
    provider->snapshot = makeSnapshot("en0", "en0", "", {{"default", "en0"}}, {"192.168.0.1"});

    int notifications = 0;
    zae::core::NetworkChangeWatcher watcher(provider, [&notifications](const zae::core::NetworkStateSnapshot&) {
        ++notifications;
    });

    check(!watcher.poll(), "при первом опросе смены сети ещё не было");
    check(notifications == 0, "обработчик не вызван без смены сети");

    provider->snapshot = makeSnapshot("en1", "en1", "", {{"default", "en1"}}, {"192.168.0.1"});
    check(watcher.poll(), "смена основного интерфейса замечена");
    check(notifications == 1, "обработчик вызван один раз");

    provider->snapshot = makeSnapshot("en1", "en2", "", {{"default", "en2"}}, {"192.168.0.1"});
    check(watcher.poll(), "смена маршрута по умолчанию замечена");
    check(notifications == 2, "обработчик вызван второй раз");

    provider->failCapture = true;
    check(!watcher.poll(), "недоступное состояние сети не считается сменой");
    check(notifications == 2, "обработчик не вызван при недоступном состоянии");
}

} // namespace

int main() {
    std::cout << "Тесты сверки состояния сети" << std::endl;

    testReconcileAfterNetworkChange();
    testMissingTunnelInterface();
    testForeignDnsOwnerIsNotTouched();
    testRouteConflictWithOtherTunnel();
    testNetworkChangeWatcher();

    std::cout << (failures == 0 ? "ТЕСТ ПРОЙДЕН" : "ТЕСТ НЕ ПРОЙДЕН") << std::endl;
    std::cout << "Проверок: " << checks << ", неудач: " << failures << std::endl;
    return failures == 0 ? 0 : 1;
}
