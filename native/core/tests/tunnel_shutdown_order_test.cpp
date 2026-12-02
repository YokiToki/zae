// Тесты порядка отключения туннелей и конфликтующих push-маршрутов.
//
// Проверяются два требования мобильного сценария:
//
//   * при остановке сначала отключаются split-туннели, полный туннель —
//     последним; маршруты и DNS не остаются без владельца;
//   * push-маршрут, занятый другим туннелем, не применяется, но и не
//     отключает туннели: конфликт возвращается понятным описанием, а уже
//     работающие туннели продолжают работать.
//
// Тесты не требуют прав root и сервера: подключение не выполняется,
// проверяется порядок остановки и правила разрешения конфликтов.

#include "zae/core/route_manager.hpp"
#include "zae/core/session_manager.hpp"

#include <algorithm>
#include <iostream>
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

/// Профиль split-туннеля: забирает в туннель одну подсеть.
std::string splitProfile(const std::string& subnet) {
    return "client\nroute " + subnet + " 255.255.255.0\n";
}

/// Профиль полного туннеля: забирает весь трафик.
std::string fullProfile() {
    return "client\nredirect-gateway def1\n";
}

/// Ищет позицию сессии в плане остановки.
int indexOf(const std::vector<zae::core::ShutdownPlanEntry>& plan, const std::string& sessionId) {
    for (std::size_t index = 0; index < plan.size(); ++index) {
        if (plan[index].sessionId == sessionId) {
            return static_cast<int>(index);
        }
    }
    return -1;
}

// --- Проверка порядка остановки --------------------------------------------

/// Split-туннели отключаются первыми, полный туннель — последним.
void testShutdownOrder() {
    std::cout << "Порядок отключения туннелей" << std::endl;

    zae::core::SessionManager manager;

    const auto splitFirst = manager.createSession(
        "профиль-split-1", splitProfile("10.8.0.0"), [](const zae::core::SessionEvent&) {});
    const auto splitSecond = manager.createSession(
        "профиль-split-2", splitProfile("192.168.10.0"), [](const zae::core::SessionEvent&) {});
    const auto full = manager.createSession(
        "профиль-full", fullProfile(), [](const zae::core::SessionEvent&) {});

    check(!splitFirst.empty() && !splitSecond.empty() && !full.empty(),
          "три туннеля созданы");

    const auto plan = manager.shutdownPlan();
    check(plan.size() == 3, "план остановки содержит все туннели");

    const int firstSplit = indexOf(plan, splitFirst);
    const int secondSplit = indexOf(plan, splitSecond);
    const int fullIndex = indexOf(plan, full);

    check(firstSplit >= 0 && secondSplit >= 0 && fullIndex >= 0,
          "все сессии найдены в плане остановки");
    check(firstSplit < secondSplit, "split-туннели отключаются в порядке создания");
    check(secondSplit < fullIndex, "полный туннель отключается последним");

    // Владелец системного DNS отключается последним в своей группе.
    int dnsOwnerIndex = -1;
    for (std::size_t index = 0; index < plan.size(); ++index) {
        if (plan[index].ownsSystemDns) {
            dnsOwnerIndex = static_cast<int>(index);
        }
    }
    check(dnsOwnerIndex >= 0, "владелец системного DNS определён");
    check(dnsOwnerIndex == fullIndex, "владелец DNS отключается последним");

    // Маршруты туннелей объявлены в учёте: до остановки они заняты.
    auto ledger = zae::core::globalRouteManager();
    check(ledger->hasDefaultRoute(full), "полный туннель держит маршрут по умолчанию");
    check(ledger->sessionRoutes(splitFirst).size() == 1, "split-туннель держит свою подсеть");

    const auto stopped = manager.stopAllOrdered();
    check(stopped.size() == 3, "остановка вернула план для всех туннелей");
    check(indexOf(stopped, splitFirst) < indexOf(stopped, full),
          "порядок остановки соблюдён при остановке");

    check(manager.sessions().empty(), "после остановки сессий не осталось");

    // Маршруты не должны остаться без владельца.
    check(!ledger->hasDefaultRoute(full), "маршрут по умолчанию снят вместе с туннелем");
    check(ledger->sessionRoutes(splitFirst).empty(),
          "маршруты split-туннеля сняты вместе с туннелем");
    check(ledger->sessionRoutes(splitSecond).empty(),
          "маршруты второго split-туннеля сняты");
}

/// Чистая функция построения плана: порядок не зависит от состояния
/// окружения.
void testBuildShutdownPlanIsPure() {
    std::cout << "Построение плана остановки" << std::endl;

    std::vector<zae::core::ShutdownPlanEntry> entries;
    entries.push_back({"session-0", true, true, 0});
    entries.push_back({"session-1", false, false, 1});
    entries.push_back({"session-2", false, false, 2});

    const auto plan = zae::core::buildShutdownPlan(entries);
    check(plan.size() == 3, "план содержит все записи");
    check(plan[0].sessionId == "session-1", "первым отключается split-туннель");
    check(plan[1].sessionId == "session-2", "вторым отключается второй split-туннель");
    check(plan[2].sessionId == "session-0", "последним отключается полный туннель");
}

// --- Проверка конфликтующего push-маршрута ---------------------------------

/// Push-маршрут, занятый другим туннелем, не применяется и не отключает
/// туннели.
void testConflictingPushRouteKeepsTunnels() {
    std::cout << "Конфликтующий push-маршрут" << std::endl;

    zae::core::RouteManager ledger;

    // Первый туннель держит маршрут по умолчанию.
    ledger.registerSession({"session-0", "первый сервер"});
    zae::core::RouteClaim defaultRoute;
    defaultRoute.prefix = "default";
    defaultRoute.defaultRoute = true;
    defaultRoute.subnet = zae::core::Subnet{0, 0};
    zae::core::RouteOpResult claimed;
    ledger.addRoute("session-0", defaultRoute, &claimed);
    check(claimed.ok, "первый туннель заявил маршрут по умолчанию");

    // Второй туннель получает от сервера маршрут по умолчанию (занят) и
    // свободную подсеть.
    zae::core::RouteClaim pushDefault;
    pushDefault.prefix = "default";
    pushDefault.defaultRoute = true;
    pushDefault.subnet = zae::core::Subnet{0, 0};

    zae::core::RouteClaim pushSubnet;
    zae::core::Subnet subnet;
    check(zae::core::parseSubnet("10.9.0.0/24", &subnet), "подсеть push-маршрута разобрана");
    pushSubnet.prefix = subnet.toString();
    pushSubnet.subnet = subnet;

    const auto decision = zae::core::decidePushRoutes("session-1", {pushDefault, pushSubnet}, ledger);

    check(!decision.conflicts.empty(), "конфликт маршрута по умолчанию обнаружен");
    check(!decision.conflicts.front().ownerId.empty(),
          "в конфликте указан владелец занятого маршрута");
    check(!decision.conflicts.front().reason.empty(),
          "конфликт описан понятным сообщением");
    check(decision.conflicts.front().reason.find("первый сервер") != std::string::npos,
          "сообщение называет конфликтующее соединение");
    check(!decision.warnings.empty(), "сформировано предупреждение для пользователя");

    check(decision.defaultRouteBlocked, "маршрут по умолчанию помечен как неприменённый");
    check(decision.allowed.size() == 1, "применяется только свободная подсеть");
    check(decision.allowed.front().prefix == "10.9.0.0/24",
          "свободная подсеть остаётся в применении");

    // Туннели не отключаются: первый туннель сохраняет свой маршрут, а
    // второй — не забирает чужой.
    check(ledger.hasDefaultRoute("session-0"), "первый туннель сохранил свой маршрут");
    check(!ledger.hasDefaultRoute("session-1"), "второй туннель не забрал чужой маршрут");
    check(ledger.routes().size() == 1, "в учёте остался только маршрут первого туннеля");

    // Свободная подсеть применяется без конфликтов.
    ledger.registerSession({"session-1", "второй сервер"});
    zae::core::RouteOpResult added;
    check(ledger.addRoute("session-1", pushSubnet, &added), "свободная подсеть заявлена вторым туннелем");
    check(ledger.sessionRoutes("session-1").size() == 1, "второй туннель работает со своим маршрутом");
}

/// Собственные маршруты сессии конфликтом не считаются.
void testOwnRoutesAreNotConflict() {
    std::cout << "Собственные маршруты сессии" << std::endl;

    zae::core::RouteManager ledger;
    ledger.registerSession({"session-0", "рабочий сервер"});

    zae::core::RouteClaim route;
    zae::core::Subnet subnet;
    check(zae::core::parseSubnet("10.8.0.0/24", &subnet), "подсеть разобрана");
    route.prefix = subnet.toString();
    route.subnet = subnet;

    zae::core::RouteOpResult added;
    check(ledger.addRoute("session-0", route, &added), "маршрут заявлен");
    check(!added.conflict.ownerId.empty() == false, "свой маршрут конфликтом не считается");

    const auto decision = zae::core::decidePushRoutes("session-0", {route}, ledger);
    check(decision.allowed.size() == 1, "свой маршрут разрешено применить");
    check(decision.conflicts.empty(), "свой маршрут не даёт конфликта");
}

} // namespace

int main() {
    std::cout << "Тесты порядка отключения туннелей" << std::endl;

    testBuildShutdownPlanIsPure();
    testShutdownOrder();
    testConflictingPushRouteKeepsTunnels();
    testOwnRoutesAreNotConflict();

    std::cout << (failures == 0 ? "ТЕСТ ПРОЙДЕН" : "ТЕСТ НЕ ПРОЙДЕН") << std::endl;
    std::cout << "Проверок: " << checks << ", неудач: " << failures << std::endl;
    return failures == 0 ? 0 : 1;
}
