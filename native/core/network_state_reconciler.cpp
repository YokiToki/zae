// Сверка желаемого и фактического состояния сети.
//
// Сверка решает, что делать с туннелями после смены сети, и выполняет
// только те изменения, которые действительно нужны. Правила проверяются в
// тестах без реальной сети: на вход подаётся снимок состояния, на выход
// получается решение.
//
// Важное ограничение: чужие ресурсы не трогаются. Если слот DNS держит
// посторонний клиент, DNS не применяется — это конфликт, а не поломка.
// Если маршрут занят другим туннелем, он не снимается: конфликт попадает
// в отчёт, а работающий туннель остаётся работающим.

#include "zae/core/network_state_reconciler.hpp"

#include <algorithm>
#include <atomic>
#include <sstream>
#include <utility>

namespace zae::core {
namespace {

/// Признак того, что интерфейс присутствует в снимке состояния.
///
/// Интерфейс считается присутствующим, если он перечислен в снимке
/// (список интерфейсов системы) или на нём висит какой-нибудь маршрут.
bool interfacePresent(const NetworkStateSnapshot& snapshot, const std::string& interface) {
    if (interface.empty()) {
        return true;
    }
    if (std::find(snapshot.interfaces.begin(), snapshot.interfaces.end(), interface) !=
        snapshot.interfaces.end()) {
        return true;
    }
    if (snapshot.defaultRouteInterface == interface) {
        return true;
    }
    for (const auto& [prefix, iface] : snapshot.routes) {
        if (iface == interface) {
            return true;
        }
    }
    return false;
}

/// Ищет в снимке маршрут с заданным префиксом.
///
/// Возвращает true, если маршрут есть. Если задан интерфейс, маршрут
/// должен висеть именно на нём.
bool routePresent(const NetworkStateSnapshot& snapshot,
                  const std::string& prefix,
                  const std::string& interface) {
    for (const auto& [network, iface] : snapshot.routes) {
        if (network != prefix) {
            continue;
        }
        if (!interface.empty() && iface != interface) {
            continue;
        }
        return true;
    }
    return false;
}

/// Признак того, что маршруты туннеля пропали из таблицы маршрутизации.
bool routesMissing(const NetworkStateSnapshot& snapshot, const DesiredTunnelState& desired) {
    if (desired.fullTunnel) {
        const bool present = routePresent(snapshot, "default", desired.interfaceName) ||
                             routePresent(snapshot, "0.0.0.0/0", desired.interfaceName);
        if (!present) {
            return true;
        }
    }

    for (const auto& subnet : desired.subnets) {
        if (!routePresent(snapshot, subnet.toString(), desired.interfaceName)) {
            return true;
        }
    }

    return false;
}

/// Строит маршруты туннеля из желаемого состояния.
std::vector<RouteClaim> routesFromDesired(const DesiredTunnelState& desired) {
    std::vector<RouteClaim> routes;

    if (desired.fullTunnel) {
        RouteClaim route;
        route.prefix = "default";
        route.defaultRoute = true;
        route.subnet = Subnet{0, 0};
        route.interface = desired.interfaceName;
        routes.push_back(route);
    }

    for (const auto& subnet : desired.subnets) {
        RouteClaim route;
        route.prefix = subnet.toString();
        route.subnet = subnet;
        route.interface = desired.interfaceName;
        routes.push_back(route);
    }

    return routes;
}

} // namespace

struct NetworkStateReconciler::Impl {
    mutable std::mutex mutex;
    std::shared_ptr<NetworkStateProvider> provider;
    std::shared_ptr<RouteManager> routes;
    std::shared_ptr<DnsManager> dns;

    /// Желаемые состояния туннелей (по идентификатору сессии).
    std::vector<std::pair<std::string, DesiredTunnelState>> desired;

    /// Ищет желаемое состояние по идентификатору сессии.
    DesiredTunnelState* find(const std::string& sessionId) {
        for (auto& [id, state] : desired) {
            if (id == sessionId) {
                return &state;
            }
        }
        return nullptr;
    }

    /// Ищет желаемое состояние по идентификатору сессии (без изменения).
    const DesiredTunnelState* find(const std::string& sessionId) const {
        for (const auto& [id, state] : desired) {
            if (id == sessionId) {
                return &state;
            }
        }
        return nullptr;
    }

    /// Пересоздаёт маршруты сессии.
    ///
    /// Маршруты снимаются и ставятся заново: после смены сети старые
    /// записи могут ссылаться на исчезнувший интерфейс. Маршрут, занятый
    /// другим туннелем, не применяется: конфликт попадает в отчёт, а
    /// чужой туннель продолжает работать.
    bool reapplyRoutes(const DesiredTunnelState& state, ReconcileReport* report) {
        if (!routes) {
            return true;
        }

        std::vector<RouteClaim> wanted = routes->sessionRoutes(state.sessionId);
        if (wanted.empty()) {
            wanted = routesFromDesired(state);
        }

        RouteOpResult removal;
        routes->removeSessionRoutes(state.sessionId, &removal);

        for (const auto& route : wanted) {
            RouteOpResult added;
            if (routes->addRoute(state.sessionId, route, &added)) {
                continue;
            }

            if (!added.conflict.ownerId.empty()) {
                report->routeConflicts.push_back(added.conflict);
                if (report->reason.empty()) {
                    report->reason = added.conflict.reason;
                }
                continue;
            }

            report->ok = false;
            report->action = ReconcileAction::Failed;
            if (report->reason.empty()) {
                report->reason = added.error;
            }
            return false;
        }

        return true;
    }

    /// Применяет DNS туннеля заново.
    bool reapplyDns(const DesiredTunnelState& state, ReconcileReport* report) {
        if (!dns || state.dnsServers.empty()) {
            return true;
        }

        DnsOpResult applied;
        dns->apply(state.sessionId, state.dnsServers, &applied);

        if (applied.conflict) {
            // Слот DNS держит посторонний клиент: его настройки не трогаем.
            report->dnsConflict = true;
            if (report->reason.empty()) {
                report->reason = applied.error;
            }
            return true;
        }

        if (!applied.ok) {
            report->ok = false;
            report->action = ReconcileAction::Failed;
            if (report->reason.empty()) {
                report->reason = applied.error;
            }
            return false;
        }

        return true;
    }
};

NetworkStateReconciler::NetworkStateReconciler(std::shared_ptr<NetworkStateProvider> provider,
                                               std::shared_ptr<RouteManager> routes,
                                               std::shared_ptr<DnsManager> dns)
    : impl_(std::make_unique<Impl>()) {
    impl_->provider = std::move(provider);
    impl_->routes = std::move(routes);
    impl_->dns = std::move(dns);
}

NetworkStateReconciler::~NetworkStateReconciler() = default;

void NetworkStateReconciler::setDesiredState(const DesiredTunnelState& state) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    if (auto* existing = impl_->find(state.sessionId)) {
        *existing = state;
        return;
    }

    impl_->desired.emplace_back(state.sessionId, state);
}

void NetworkStateReconciler::removeDesiredState(const std::string& sessionId) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    for (auto it = impl_->desired.begin(); it != impl_->desired.end(); ++it) {
        if (it->first == sessionId) {
            impl_->desired.erase(it);
            return;
        }
    }
}

std::vector<DesiredTunnelState> NetworkStateReconciler::desiredStates() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    std::vector<DesiredTunnelState> result;
    result.reserve(impl_->desired.size());
    for (const auto& [id, state] : impl_->desired) {
        result.push_back(state);
    }
    return result;
}

ReconcileReport NetworkStateReconciler::compare(const NetworkStateSnapshot& actual) const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    ReconcileReport report;

    bool needRoutes = false;
    bool needDns = false;

    for (const auto& [sessionId, desired] : impl_->desired) {
        // Интерфейс туннеля исчез: восстановиться нельзя, туннель надо
        // переподключать.
        if (!desired.interfaceName.empty() && !interfacePresent(actual, desired.interfaceName)) {
            report.ok = false;
            report.action = ReconcileAction::Failed;
            report.reason = "интерфейс туннеля «" + desired.interfaceName + "» (сессия " +
                            desired.sessionName + ") не найден после смены сети";
            report.affectedSessions.push_back(sessionId);
            return report;
        }

        if (routesMissing(actual, desired)) {
            needRoutes = true;
            report.affectedSessions.push_back(sessionId);
        }

        if (desired.ownsSystemDns && !desired.dnsServers.empty() &&
            !sameDnsServers(actual.dnsServers, desired.dnsServers)) {
            needDns = true;
            if (std::find(report.affectedSessions.begin(), report.affectedSessions.end(),
                          sessionId) == report.affectedSessions.end()) {
                report.affectedSessions.push_back(sessionId);
            }
        }
    }

    if (needRoutes && needDns) {
        report.action = ReconcileAction::ReapplyAll;
        report.reason = "после смены сети требуется восстановить маршруты и DNS";
    } else if (needRoutes) {
        report.action = ReconcileAction::ReapplyRoutes;
        report.reason = "после смены сети требуется восстановить маршруты";
    } else if (needDns) {
        report.action = ReconcileAction::ReapplyDns;
        report.reason = "после смены сети требуется восстановить DNS";
    }

    return report;
}

ReconcileReport NetworkStateReconciler::reconcile(const NetworkStateSnapshot& actual) {
    ReconcileReport report = compare(actual);

    if (!report.ok) {
        return report;
    }

    if (report.action == ReconcileAction::None) {
        return report;
    }

    std::lock_guard<std::mutex> lock(impl_->mutex);

    const bool needRoutes = report.action == ReconcileAction::ReapplyRoutes ||
                            report.action == ReconcileAction::ReapplyAll;
    const bool needDns =
        report.action == ReconcileAction::ReapplyDns || report.action == ReconcileAction::ReapplyAll;

    for (const auto& [sessionId, desired] : impl_->desired) {
        const bool affected =
            std::find(report.affectedSessions.begin(), report.affectedSessions.end(), sessionId) !=
            report.affectedSessions.end();
        if (!affected) {
            continue;
        }

        if (needRoutes && !impl_->reapplyRoutes(desired, &report)) {
            return report;
        }
        if (needDns && desired.ownsSystemDns && !impl_->reapplyDns(desired, &report)) {
            return report;
        }
    }

    return report;
}

std::shared_ptr<NetworkStateProvider> NetworkStateReconciler::provider() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->provider;
}

ReconcileReport NetworkStateReconciler::reconcile() {
    std::shared_ptr<NetworkStateProvider> provider;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        provider = impl_->provider;
    }

    if (!provider) {
        ReconcileReport report;
        report.ok = false;
        report.action = ReconcileAction::Failed;
        report.reason = "отсутствует источник состояния сети";
        return report;
    }

    NetworkStateSnapshot snapshot;
    std::string error;
    if (!provider->capture(&snapshot, &error)) {
        ReconcileReport report;
        report.ok = false;
        report.action = ReconcileAction::Failed;
        report.reason = "не удалось снять состояние сети: " + error;
        return report;
    }

    return reconcile(snapshot);
}

// --- Наблюдатель за сменой сети ---------------------------------------------

struct NetworkChangeWatcher::Impl {
    std::shared_ptr<NetworkStateProvider> provider;
    NetworkChangeWatcher::Handler handler;

    mutable std::mutex mutex;
    std::thread thread;
    std::atomic<bool> running{false};
    std::atomic<bool> stopping{false};

    /// Последний наблюдённый снимок.
    NetworkStateSnapshot last;

    /// Признак того, что снимок уже снят.
    bool hasLast = false;

    /// Определяет, сменилась ли сеть.
    static bool networkChanged(const NetworkStateSnapshot& last, const NetworkStateSnapshot& current) {
        if (last.primaryInterface != current.primaryInterface) {
            return true;
        }
        if (last.defaultRouteInterface != current.defaultRouteInterface) {
            return true;
        }
        if (last.defaultRouteGateway != current.defaultRouteGateway) {
            return true;
        }
        return false;
    }
};

NetworkChangeWatcher::NetworkChangeWatcher(std::shared_ptr<NetworkStateProvider> provider,
                                           Handler handler)
    : impl_(std::make_unique<Impl>()) {
    impl_->provider = std::move(provider);
    impl_->handler = std::move(handler);
}

NetworkChangeWatcher::~NetworkChangeWatcher() {
    stop();
}

bool NetworkChangeWatcher::start(std::chrono::milliseconds interval, std::string* error) {
    if (impl_->running.load()) {
        return true;
    }
    if (!impl_->provider) {
        if (error) {
            *error = "отсутствует источник состояния сети";
        }
        return false;
    }
    if (interval.count() <= 0) {
        if (error) {
            *error = "интервал наблюдения должен быть положительным";
        }
        return false;
    }

    impl_->stopping.store(false);
    impl_->running.store(true);

    impl_->thread = std::thread([this, interval]() {
        while (!impl_->stopping.load()) {
            poll();
            std::this_thread::sleep_for(interval);
        }
        impl_->running.store(false);
    });

    return true;
}

void NetworkChangeWatcher::stop() {
    impl_->stopping.store(true);
    if (impl_->thread.joinable()) {
        impl_->thread.join();
    }
    impl_->running.store(false);
}

bool NetworkChangeWatcher::running() const {
    return impl_->running.load();
}

bool NetworkChangeWatcher::poll() {
    if (!impl_->provider) {
        return false;
    }

    NetworkStateSnapshot snapshot;
    std::string error;
    if (!impl_->provider->capture(&snapshot, &error)) {
        return false;
    }

    bool changed = false;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        if (!impl_->hasLast) {
            impl_->hasLast = true;
        } else {
            changed = Impl::networkChanged(impl_->last, snapshot);
        }
        impl_->last = snapshot;
    }

    if (changed && impl_->handler) {
        impl_->handler(snapshot);
    }

    return changed;
}

} // namespace zae::core
