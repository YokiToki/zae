// Тесты единого реестра сетевого состояния.
//
// Проверяются правила владения ресурсами, разрешения конфликтов, выбор
// владельца системного DNS, снимок исходного состояния и восстановление
// после аварийного завершения процесса.
//
// Тесты не требуют прав root и не меняют состояние системы: вместо
// платформенного слоя используется подставная реализация, которая
// записывает применённые маршруты и адреса DNS в память.

#include "zae/core/network_registry.hpp"

#include <algorithm>
#include <cstdio>
#include <filesystem>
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

/// Подставной платформенный слой: ничего не меняет в системе.
class FakeBackend final : public zae::core::NetworkStateBackend {
  public:
    /// Применённые маршруты в виде префиксов.
    std::set<std::string> routes;

    /// Текущие системные адреса DNS.
    std::vector<std::string> dnsServers;

    /// Состояние DNS, которое было до первого изменения.
    std::vector<std::string> initialDns{"10.0.0.1", "10.0.0.2"};

    /// Состояние маршрутов, которое было до первого изменения.
    std::vector<std::pair<std::string, std::string>> initialRoutes{
        {"default", "en0"},
        {"192.168.0.0/24", "en0"},
    };

    /// Счётчик вызовов восстановления DNS.
    int dnsRestoreCount = 0;

    /// Счётчик вызовов возврата к снимку.
    int snapshotApplyCount = 0;

    bool applyRoute(const zae::core::RouteResource& route, std::string* error) override {
        (void)error;
        routes.insert(route.prefix);
        return true;
    }

    bool removeRoute(const zae::core::RouteResource& route, std::string* error) override {
        (void)error;
        routes.erase(route.prefix);
        return true;
    }

    bool applyDns(const std::vector<std::string>& servers, std::string* error) override {
        (void)error;
        dnsServers = servers;
        return true;
    }

    bool restoreDns(const std::vector<std::string>& snapshotServers, std::string* error) override {
        (void)error;
        ++dnsRestoreCount;
        dnsServers = snapshotServers;
        return true;
    }

    bool captureSnapshot(zae::core::NetworkSnapshot* snapshot, std::string* error) override {
        (void)error;
        snapshot->valid = true;
        snapshot->routes = initialRoutes;
        snapshot->dnsServers = initialDns;
        return true;
    }

    bool applySnapshot(const zae::core::NetworkSnapshot& snapshot, std::string* error) override {
        (void)error;
        ++snapshotApplyCount;

        // Маршруты, которых нет в снимке, считаются осиротевшими.
        std::set<std::string> expected;
        for (const auto& [prefix, iface] : snapshot.routes) {
            (void)iface;
            expected.insert(prefix);
        }
        routes = expected;
        dnsServers = snapshot.dnsServers;
        return true;
    }
};

/// Готовит маршрут из префикса.
zae::core::RouteResource makeRoute(const std::string& prefix, const std::string& iface = "utun3") {
    zae::core::RouteResource route;
    zae::core::parseRoutePrefix(prefix, &route);
    route.interface = iface;
    return route;
}

/// Ищет ресурс определённого типа и владельца.
const zae::core::OwnedResource* findResource(const std::vector<zae::core::OwnedResource>& resources,
                                              zae::core::ResourceKind kind,
                                              const std::string& ownerId) {
    for (const auto& resource : resources) {
        if (resource.kind == kind && resource.ownerId == ownerId) {
            return &resource;
        }
    }
    return nullptr;
}

// --- Проверки ----------------------------------------------------------------

/// 6.1: два соединения меняют маршруты — конфликта нет.
void testIndependentRoutes() {
    std::cout << "[6.1] два соединения меняют маршруты независимо" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Рабочий VPN"});
    registry.registerSession({"s2", "Домашний VPN"});

    zae::core::RegistryResult result;
    check(registry.applyRoute("s1", makeRoute("10.8.0.0/24"), &result), "маршрут первого соединения применён");
    check(registry.applyRoute("s2", makeRoute("10.9.0.0/24"), &result), "маршрут второго соединения применён");

    check(backend->routes.count("10.8.0.0/24") == 1, "маршрут первого соединения в системе");
    check(backend->routes.count("10.9.0.0/24") == 1, "маршрут второго соединения в системе");

    const auto resources = registry.resources();
    check(findResource(resources, zae::core::ResourceKind::Route, "s1") != nullptr,
          "маршрут закреплён за первым соединением");
    check(findResource(resources, zae::core::ResourceKind::Route, "s2") != nullptr,
          "маршрут закреплён за вторым соединением");
}

/// 6.1: завершение одного соединения не снимает ресурсы другого.
void testReleaseKeepsForeignResources() {
    std::cout << "[6.1] завершение соединения не трогает чужие ресурсы" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Рабочий VPN"});
    registry.registerSession({"s2", "Домашний VPN"});
    registry.setPrimarySession("s1");

    zae::core::RegistryResult result;
    registry.applyRoute("s1", makeRoute("10.8.0.0/24"), &result);
    registry.applyRoute("s2", makeRoute("10.9.0.0/24"), &result);
    registry.applyDns("s1", {"10.8.0.53"}, &result);
    registry.applyDns("s2", {"10.9.0.53"}, &result);

    check(backend->dnsServers == std::vector<std::string>{"10.8.0.53"},
          "системный DNS принадлежит основному соединению");

    check(registry.releaseSession("s2", &result), "завершение второго соединения выполнено");

    check(backend->routes.count("10.8.0.0/24") == 1, "маршрут первого соединения остался");
    check(backend->routes.count("10.9.0.0/24") == 0, "маршрут второго соединения снят");
    check(backend->dnsServers == std::vector<std::string>{"10.8.0.53"},
          "системный DNS основного соединения не изменён");
}

/// 6.3: конфликт маршрутов называет конфликтующее соединение.
void testRouteConflict() {
    std::cout << "[6.3] конфликт маршрутов называет конфликтующее соединение" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Рабочий VPN"});
    registry.registerSession({"s2", "Домашний VPN"});

    zae::core::RegistryResult result;
    registry.applyRoute("s1", makeRoute("10.8.0.0/24"), &result);

    const bool applied = registry.applyRoute("s2", makeRoute("10.8.0.0/24"), &result);

    check(!applied, "маршрут занят: применение отклонено");
    check(result.error.find("Рабочий VPN") != std::string::npos,
          "сообщение об ошибке называет конфликтующее соединение");
    check(result.conflictOwnerId == "s1", "указано соединение-владелец маршрута");
    check(result.conflictOwnerName == "Рабочий VPN", "указано имя соединения-владельца");
    check(backend->routes.count("10.8.0.0/24") == 1, "маршрут конфликтующего соединения не изменён");

    // Пересекающиеся, но разные подсети — тоже конфликт.
    check(!registry.applyRoute("s2", makeRoute("10.8.0.0/16"), &result),
          "пересекающаяся подсеть отклонена");
    check(result.error.find("Рабочий VPN") != std::string::npos,
          "сообщение о пересечении называет конфликтующее соединение");

    // Непересекающаяся подсеть применяется.
    check(registry.applyRoute("s2", makeRoute("10.9.0.0/24"), &result),
          "непересекающаяся подсеть применена");

    // Маршрут по умолчанию конфликтует только с маршрутом по умолчанию.
    check(registry.applyRoute("s2", makeRoute("default"), &result), "маршрут по умолчанию применён");
    check(!registry.applyRoute("s1", makeRoute("default"), &result),
          "второй маршрут по умолчанию отклонён");
    check(result.error.find("Домашний VPN") != std::string::npos,
          "сообщение о маршруте по умолчанию называет конфликтующее соединение");
}

/// 6.3: выбор конфликтующего соединения детерминирован.
void testDeterministicConflict() {
    std::cout << "[6.3] выбор конфликтующего соединения детерминирован" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"first", "Первый"});
    registry.registerSession({"second", "Второй"});
    registry.registerSession({"third", "Третий"});

    zae::core::RegistryResult result;
    registry.applyRoute("first", makeRoute("10.0.0.0/16"), &result);
    registry.applyRoute("second", makeRoute("10.1.0.0/16"), &result);
    registry.applyRoute("third", makeRoute("10.2.0.0/16"), &result);

    // Первым зарегистрированным считается первый конфликтующий: выбор не
    // зависит от порядка обхода map'а в реестре.
    check(!registry.applyRoute("third", makeRoute("10.0.0.0/8"), &result),
          "конфликт с префиксом первого соединения");
    check(result.conflictOwnerId == "first", "выбрано первое зарегистрированное соединение");

    check(!registry.applyRoute("third", makeRoute("10.1.0.0/16"), &result),
          "конфликт с префиксом второго соединения");
    check(result.conflictOwnerId == "second", "выбрано второе зарегистрированное соединение");
}

/// 6.4: системный DNS применяет только основное соединение.
void testDnsOwnership() {
    std::cout << "[6.4] системный DNS только у основного соединения" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Рабочий VPN"});
    registry.registerSession({"s2", "Домашний VPN"});
    registry.setPrimarySession("s1");

    zae::core::RegistryResult result;

    const bool primaryOk = registry.applyDns("s1", {"10.8.0.53"}, &result);
    check(primaryOk && result.applied, "основное соединение применяет DNS системно");
    check(backend->dnsServers == std::vector<std::string>{"10.8.0.53"}, "в системе адреса основного соединения");

    const bool secondaryOk = registry.applyDns("s2", {"10.9.0.53"}, &result);
    check(secondaryOk, "запрос DNS дополнительного соединения принят");
    check(!result.applied, "дополнительное соединение не применяет DNS системно");
    check(backend->dnsServers == std::vector<std::string>{"10.8.0.53"},
          "системный DNS остался у основного соединения");

    const auto resources = registry.resources();
    const auto* secondary = findResource(resources, zae::core::ResourceKind::Dns, "s2");
    check(secondary != nullptr && !secondary->systemApplied,
          "у дополнительного соединения DNS зарегистрирован, но не применён системно");
}

/// 6.5: завершение основного соединения возвращает DNS к снимку.
void testDnsRestoreOnPrimaryEnd() {
    std::cout << "[6.5] завершение основного соединения возвращает DNS к снимку" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Рабочий VPN"});
    registry.registerSession({"s2", "Домашний VPN"});
    registry.setPrimarySession("s1");

    zae::core::RegistryResult result;
    registry.applyDns("s1", {"10.8.0.53"}, &result);
    registry.applyDns("s2", {"10.9.0.53"}, &result);

    check(backend->dnsServers == std::vector<std::string>{"10.8.0.53"}, "системный DNS принадлежит основному");

    check(registry.releaseSession("s1", &result), "завершение основного соединения выполнено");
    check(backend->dnsServers == backend->initialDns,
          "системный DNS соответствует снимку, снятому до туннелей");
    check(backend->dnsRestoreCount == 1, "восстановление DNS выполнено один раз");

    // Маршрут второго соединения при этом не тронут.
    registry.applyRoute("s2", makeRoute("10.9.0.0/24"), &result);
    check(registry.releaseSession("s1", &result), "повторное завершение безопасно");
}

/// 6.2: снимок снимается один раз — перед первым изменением.
void testSnapshotTakenOnce() {
    std::cout << "[6.2] снимок снимается один раз" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Рабочий VPN"});
    registry.setPrimarySession("s1");

    check(!registry.hasSnapshot(), "до первого изменения снимка нет");

    zae::core::RegistryResult result;
    registry.applyRoute("s1", makeRoute("10.8.0.0/24"), &result);
    check(registry.hasSnapshot(), "снимок снят перед первым изменением");

    const zae::core::NetworkSnapshot first = registry.snapshot();
    check(first.dnsServers == backend->initialDns, "снимок содержит исходные адреса DNS");
    check(first.routes.size() == backend->initialRoutes.size(), "снимок содержит исходные маршруты");

    // Изменение состояния после снимка не должно менять снимок.
    backend->dnsServers = {"10.8.0.53"};
    registry.applyDns("s1", {"10.8.0.53"}, &result);

    const zae::core::NetworkSnapshot second = registry.snapshot();
    check(second.dnsServers == first.dnsServers, "снимок не меняется после применения DNS");
    check(second.routes.size() == first.routes.size(), "снимок не меняется после применения маршрутов");
}

/// 6.6: завершение соединений в произвольном порядке.
void testArbitraryDisconnectOrder() {
    std::cout << "[6.6] завершение соединений в произвольном порядке" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    registry.registerSession({"s1", "Первый"});
    registry.registerSession({"s2", "Второй"});
    registry.registerSession({"s3", "Третий"});
    registry.setPrimarySession("s2");

    zae::core::RegistryResult result;
    registry.applyRoute("s1", makeRoute("10.1.0.0/24"), &result);
    registry.applyRoute("s2", makeRoute("10.2.0.0/24"), &result);
    registry.applyRoute("s3", makeRoute("10.3.0.0/24"), &result);
    registry.applyDns("s2", {"10.2.0.53"}, &result);

    // Завершаем не основное первым.
    check(registry.releaseSession("s3", &result), "завершено третье соединение");
    check(backend->routes.count("10.1.0.0/24") == 1, "маршрут первого соединения на месте");
    check(backend->routes.count("10.2.0.0/24") == 1, "маршрут второго соединения на месте");
    check(backend->routes.count("10.3.0.0/24") == 0, "маршрут третьего соединения снят");
    check(backend->dnsServers == std::vector<std::string>{"10.2.0.53"}, "системный DNS не изменился");

    // Теперь основное.
    check(registry.releaseSession("s2", &result), "завершено основное соединение");
    check(backend->dnsServers == backend->initialDns, "системный DNS возвращён к снимку");
    check(backend->routes.count("10.1.0.0/24") == 1, "маршрут первого соединения остался");

    // И последнее.
    check(registry.releaseSession("s1", &result), "завершено оставшееся соединение");
    check(backend->routes.empty(), "маршрутов в системе не осталось");
    check(backend->dnsRestoreCount == 1, "DNS восстанавливался только при завершении владельца");
}

/// 6.2 и 6.6: восстановление после аварийного завершения процесса.
void testCrashRecovery() {
    std::cout << "[6.2] восстановление после аварийного завершения процесса" << std::endl;

    auto store = zae::core::makeMemoryStateStore();

    // Первый процесс: соединение поднимается, применяет маршрут и DNS.
    {
        auto backend = std::make_shared<FakeBackend>();
        zae::core::NetworkRegistry registry(backend, store);

        zae::core::RegistryResult result;
        registry.registerSession({"s1", "Рабочий VPN"});
        registry.setPrimarySession("s1");
        registry.applyRoute("s1", makeRoute("10.8.0.0/24"), &result);
        registry.applyDns("s1", {"10.8.0.53"}, &result);

        check(backend->routes.count("10.8.0.0/24") == 1, "маршрут применён до аварии");
        check(store->exists(), "состояние сохранено на диск аварии");
    }

    // Второй процесс: система в том же состоянии, что было перед аварией.
    {
        auto backend = std::make_shared<FakeBackend>();
        backend->routes.insert("10.8.0.0/24");
        backend->dnsServers = {"10.8.0.53"};

        zae::core::NetworkRegistry registry(backend, store);

        zae::core::RegistryResult result;
        check(registry.recover(&result), "восстановление выполнено");
        check(backend->routes.count("10.8.0.0/24") == 0, "осиротевший маршрут снят");
        check(backend->dnsServers == backend->initialDns, "системный DNS соответствует снимку");
        check(backend->snapshotApplyCount == 1, "состояние возвращено к снимку");

        check(registry.hasSnapshot(), "снимок сохранён после восстановления");
        check(registry.snapshot().dnsServers == backend->initialDns, "снимок содержит исходные адреса DNS");
        check(registry.resources().empty(), "список ресурсов очищен после восстановления");
    }
}

/// 6.2: восстановление без сохранённого состояния ничего не делает.
void testRecoveryWithoutState() {
    std::cout << "[6.2] восстановление без сохранённого состояния" << std::endl;

    auto backend = std::make_shared<FakeBackend>();
    zae::core::NetworkRegistry registry(backend, zae::core::makeMemoryStateStore());

    zae::core::RegistryResult result;
    check(registry.recover(&result), "восстановление без состояния успешно");
    check(backend->snapshotApplyCount == 0, "состояние системы не изменялось");
}

/// 6.2: состояние переживает перезапуск процесса через файл.
void testStateFileRoundTrip() {
    std::cout << "[6.2] состояние переживает перезапуск процесса" << std::endl;

    const std::string path = (std::filesystem::temp_directory_path() / "zae-network-registry-test-state").string();
    {
        auto backend = std::make_shared<FakeBackend>();
        auto store = zae::core::makeFileStateStore(path);
        zae::core::NetworkRegistry registry(backend, store);

        zae::core::RegistryResult result;
        registry.registerSession({"s1", "Рабочий VPN"});
        registry.applyRoute("s1", makeRoute("10.8.0.0/24"), &result);
        registry.applyDns("s1", {"10.8.0.53"}, &result);

        check(store->exists(), "файл состояния создан");
    }

    {
        auto backend = std::make_shared<FakeBackend>();
        auto store = zae::core::makeFileStateStore(path);
        zae::core::NetworkRegistry registry(backend, store);

        zae::core::RegistryResult result;
        check(registry.recover(&result), "восстановление по файлу выполнено");
        check(backend->routes.count("10.8.0.0/24") == 0, "осиротевший маршрут снят");
        check(backend->dnsServers == backend->initialDns, "системный DNS соответствует снимку");
    }

    std::remove(path.c_str());
}

/// Разбор префиксов маршрутов.
void testParseRoutePrefix() {
    std::cout << "разбор префиксов маршрутов" << std::endl;

    zae::core::RouteResource route;

    check(zae::core::parseRoutePrefix("default", &route) && route.defaultRoute,
          "префикс default распознан");
    check(zae::core::parseRoutePrefix("0.0.0.0/0", &route) && route.defaultRoute,
          "префикс 0.0.0.0/0 распознан как маршрут по умолчанию");
    check(zae::core::parseRoutePrefix("10.8.0.0/24", &route) && !route.defaultRoute &&
              route.subnet.prefixLength == 24,
          "подсеть 10.8.0.0/24 разобрана");
    check(!zae::core::parseRoutePrefix("не-адрес/24", &route), "некорректный адрес отвергнут");
    check(!zae::core::parseRoutePrefix("10.8.0.0", &route), "префикс без длины отвергнут");
}

} // namespace

int main() {
    std::cout << "Тесты реестра сетевого состояния" << std::endl;

    testParseRoutePrefix();
    testIndependentRoutes();
    testReleaseKeepsForeignResources();
    testRouteConflict();
    testDeterministicConflict();
    testDnsOwnership();
    testDnsRestoreOnPrimaryEnd();
    testSnapshotTakenOnce();
    testArbitraryDisconnectOrder();
    testCrashRecovery();
    testRecoveryWithoutState();
    testStateFileRoundTrip();

    std::cout << "Проверок: " << checks << ", ошибок: " << failures << std::endl;
    if (failures != 0) {
        std::cout << "ТЕСТ НЕ ПРОЙДЕН" << std::endl;
        return 1;
    }
    std::cout << "ТЕСТ ПРОЙДЕН" << std::endl;
    return 0;
}
