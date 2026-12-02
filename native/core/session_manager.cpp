// Реестр VPN-сессий.
//
// Менеджер владеет сессиями и защищает реестр мьютексом: к сессиям
// обращаются как поток подключения (события), так и потоки интерфейса
// (UI запрашивает состояние и останавливает туннель).

#include "zae/core/mac_dns.hpp"
#include "zae/core/session_manager.hpp"

#include "zae/core/config_validator.hpp"
#include "zae/core/route_manager.hpp"

#include <algorithm>
#include <atomic>
#include <iostream>
#include <utility>

namespace zae::core {

struct SessionManager::Impl {
    mutable std::mutex mutex;
    std::map<std::string, std::shared_ptr<Session>> sessions;
    /// Маршрутные планы активных сессий — по идентификатору сессии.
    std::map<std::string, RoutePlan> routePlans;
    /// Порядковые номера создания сессий — по идентификатору сессии.
    ///
    /// Они делают порядок остановки детерминированным: сессии одного вида
    /// отключаются в порядке создания, а не в порядке обхода map'а.
    std::map<std::string, std::uint64_t> sessionOrder;
    /// Идентификатор соединения, которому принадлежит системный DNS.
    ///
    /// На macOS ядро записывает DNS в конфигурацию primary-сетевого сервиса
    /// — это единственный глобальный слот. Применять его может только одно
    /// соединение, иначе второе перезапишет DNS первого. По политике D5
    /// владельцем становится основное соединение (то, что перенаправляет
    /// трафик по умолчанию), а при его отсутствии — первое активное.
    std::string dnsOwnerId;
    /// Есть ли в системе один общий слот системного DNS.
    ///
    /// На macOS слот один на всю систему, поэтому DNS применяет только
    /// один туннель. На Android DNS задаётся каждому VPN-интерфейсу
    /// отдельно, и общий слот не нужен: адреса DNS каждого туннеля
    /// применяются его собственным адаптером.
    bool globalDnsSlot = true;
    /// Управление системным DNS для передачи слота между туннелями.
    std::shared_ptr<SystemDnsController> dnsController;
    /// Сверка состояния сети: восстанавливает маршруты и DNS после смены сети.
    std::shared_ptr<NetworkStateReconciler> reconciler;
    std::atomic<std::uint64_t> counter{0};

    /// Собирает записи плана остановки по активным сессиям.
    ///
    /// Метод вызывается под мьютексом реестра.
    std::vector<ShutdownPlanEntry> collectShutdownEntries() const {
        std::vector<ShutdownPlanEntry> entries;
        entries.reserve(sessions.size());

        for (const auto& [id, session] : sessions) {
            ShutdownPlanEntry entry;
            entry.sessionId = id;
            entry.order = sessionOrder.count(id) != 0 ? sessionOrder.at(id) : 0;

            const auto planIt = routePlans.find(id);
            if (planIt != routePlans.end()) {
                entry.fullTunnel = planIt->second.fullTunnel;
            }

            // Владельцем DNS считается сессия, которой менеджер разрешил
            // системный DNS: именно её адреса применяются к системе.
            entry.ownsSystemDns = (dnsOwnerId == id) && globalDnsSlot;

            entries.push_back(entry);
        }

        return entries;
    }

    /// Применяет DNS сессии к системе (передача слота DNS).
    void applyDnsOfSession(const std::shared_ptr<Session>& session) {
        if (!session) {
            return;
        }

        const auto info = session->tunnelInfo();
        if (info.dnsServers.empty() || !dnsController) {
            return;
        }

        std::string error;
        if (!dnsController->applyServers(info.dnsServers, &error)) {
            std::cerr << "Не удалось передать слот DNS: " << error << std::endl;
        }
    }

    /// Передаёт слот DNS следующему работающему туннелю.
    ///
    /// Слот DNS в системе один, поэтому после остановки его владельца
    /// адреса DNS должны достаться тому туннелю, который ещё работает.
    /// Вызывается вне мьютека реестра.
    void handoverDnsSlot(const std::string& stoppedSessionId) {
        std::shared_ptr<Session> next;
        {
            std::lock_guard<std::mutex> lock(mutex);
            // Сначала предпочитается full-tunnel: он перехватывает весь
            // трафик, и его DNS важнее.
            for (const auto& [id, session] : sessions) {
                if (id == stoppedSessionId) {
                    continue;
                }
                const auto planIt = routePlans.find(id);
                const bool fullTunnel =
                    planIt != routePlans.end() && planIt->second.fullTunnel;
                if (fullTunnel) {
                    next = session;
                    dnsOwnerId = id;
                    break;
                }
            }

            if (!next) {
                for (const auto& [id, session] : sessions) {
                    if (id == stoppedSessionId) {
                        continue;
                    }
                    next = session;
                    dnsOwnerId = id;
                    break;
                }
            }
        }

        if (next) {
            applyDnsOfSession(next);
        }
    }
};

SessionManager::SessionManager()
    : impl_(std::make_unique<Impl>()) {
}

void SessionManager::setGlobalDnsSlot(bool global) {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->globalDnsSlot = global;
}

SessionManager::~SessionManager() {
    stopAll();
}

namespace {

/// Проверяет совместимость плана с уже активными сессиями.
///
/// Возвращает текст ошибки либо пустую строку, если конфликтов нет.
std::string findRouteConflict(const RoutePlan& plan,
                              const std::vector<std::pair<std::string, RoutePlan>>& active) {
    for (const auto& [id, other] : active) {
        if (plan.fullTunnel && other.fullTunnel) {
            return "Маршрут по умолчанию уже занят соединением " + id;
        }

        for (const auto& subnet : plan.subnets) {
            for (const auto& otherSubnet : other.subnets) {
                if (subnet.overlaps(otherSubnet)) {
                    return "Подсеть " + subnet.toString() + " пересекается с " +
                           otherSubnet.toString() + " соединения " + id;
                }
            }
        }
    }
    return {};
}

/// Заявляет маршруты сессии в глобальном учёте занятых префиксов.
///
/// Учёт нужен платформенному адаптеру: он применяет push-маршруты сервера
/// сам и должен знать, какие префиксы уже заняты другими туннелями.
void claimSessionRoutes(const std::string& sessionId, const std::string& profileId,
                        const RoutePlan& plan) {
    auto ledger = globalRouteManager();
    ledger->registerSession({sessionId, profileId});

    if (plan.fullTunnel) {
        RouteClaim route;
        route.prefix = "default";
        route.defaultRoute = true;
        route.subnet = Subnet{0, 0};
        RouteOpResult result;
        ledger->addRoute(sessionId, route, &result);
    }

    for (const auto& subnet : plan.subnets) {
        RouteClaim route;
        route.prefix = subnet.toString();
        route.subnet = subnet;
        RouteOpResult result;
        ledger->addRoute(sessionId, route, &result);
    }
}

/// Убирает маршруты сессии из глобального учёта.
void releaseSessionRoutes(const std::string& sessionId) {
    auto ledger = globalRouteManager();
    RouteOpResult result;
    ledger->removeSessionRoutes(sessionId, &result);
    ledger->unregisterSession(sessionId);
}

} // namespace

std::vector<ShutdownPlanEntry> buildShutdownPlan(std::vector<ShutdownPlanEntry> sessions) {
    // Порядок остановки:
    //   * split-туннели идут первыми, full-туннель — последним;
    //   * внутри группы порядок соответствует порядку создания сессий;
    //   * владелец системного DNS отключается последним в своей группе.
    std::stable_sort(sessions.begin(), sessions.end(),
                     [](const ShutdownPlanEntry& left, const ShutdownPlanEntry& right) {
                         const int leftGroup = left.fullTunnel ? 1 : 0;
                         const int rightGroup = right.fullTunnel ? 1 : 0;
                         if (leftGroup != rightGroup) {
                             return leftGroup < rightGroup;
                         }
                         if (left.ownsSystemDns != right.ownsSystemDns) {
                             return !left.ownsSystemDns;
                         }
                         return left.order < right.order;
                     });
    return sessions;
}

std::string SessionManager::createSession(const std::string& profileId,
                                          const std::string& config,
                                          EventSink sink,
                                          SessionOptions options) {
    const auto index = impl_->counter.fetch_add(1);
    const auto id = "session-" + std::to_string(index);

    auto session = std::make_shared<Session>(id, profileId);

    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->sessions.emplace(id, session);
    }

    // Проверка маршрутов выполняется до запуска сессии: конфликт должен
    // определяться детерминированно, а не в момент применения маршрутов
    // ядром.
    const auto plan = analyzeRoutes(config);
    std::string conflict;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        std::vector<std::pair<std::string, RoutePlan>> active;
        active.reserve(impl_->routePlans.size());
        for (const auto& [sessionId, routePlan] : impl_->routePlans) {
            active.emplace_back(sessionId, routePlan);
        }
        conflict = findRouteConflict(plan, active);
        if (conflict.empty()) {
            impl_->routePlans.emplace(id, plan);
            impl_->sessionOrder.emplace(id, index);
            // Маршруты сессии заявляются в глобальном учёте: платформенный
            // адаптер сверяет с ним push-маршруты сервера и не отбирает
            // чужой маршрут.
            claimSessionRoutes(id, profileId, plan);
        }
    }

    if (!conflict.empty()) {
        SessionEvent event;
        event.kind = SessionEvent::Kind::Error;
        event.message = conflict;
        if (sink) {
            sink(event);
        }
        return id;
    }

    // Назначение владельца системного DNS.
    //
    // Ядро на macOS пишет DNS в конфигурацию primary-сетевого сервиса —
    // это единственный глобальный слот, поэтому применять его может только
    // одно соединение. Владельцем становится соединение с маршрутом по
    // умолчанию (оно перехватывает весь трафик), а если такого нет — первое
    // активное соединение. Остальные соединения push-опцию DNS отбрасывают
    // и системные настройки не трогают.
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        const bool ownerIsFullTunnel = [&]() {
            if (impl_->dnsOwnerId.empty()) {
                return false;
            }
            const auto it = impl_->routePlans.find(impl_->dnsOwnerId);
            return it != impl_->routePlans.end() && it->second.fullTunnel;
        }();

        if (!impl_->globalDnsSlot) {
            // Общего слота DNS в системе нет: каждое соединение применяет
            // свои адреса DNS собственным адаптером.
            options.applySystemDns = true;
        } else if (impl_->dnsOwnerId.empty() || (plan.fullTunnel && !ownerIsFullTunnel)) {
            impl_->dnsOwnerId = id;
            options.applySystemDns = true;
        } else {
            options.applySystemDns = false;
        }
    }

    session->start(config, std::move(sink), std::move(options));

    return id;
}

void SessionManager::stopSession(const std::string& sessionId) {
    std::shared_ptr<Session> session;
    bool wasDnsOwner = false;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        const auto it = impl_->sessions.find(sessionId);
        if (it == impl_->sessions.end()) {
            return;
        }
        session = it->second;
        impl_->sessions.erase(it);
        impl_->routePlans.erase(sessionId);
        impl_->sessionOrder.erase(sessionId);
        if (impl_->dnsOwnerId == sessionId) {
            // Владелец системного DNS остановлен: слот освобождается, его
            // сможет занять следующее соединение.
            impl_->dnsOwnerId.clear();
            wasDnsOwner = true;
        }
    }

    // stop() блокируется до завершения потока подключения, поэтому
    // вызывается вне мьютека реестра.
    session->stop();

    // Маршруты сессии снимаются: они не должны остаться без владельца.
    releaseSessionRoutes(sessionId);

    // Если слот DNS освободился, а другие туннели ещё работают, слот
    // передаётся следующему туннелю.
    if (wasDnsOwner) {
        impl_->handoverDnsSlot(sessionId);
    }
}

void SessionManager::setSystemDnsController(std::shared_ptr<SystemDnsController> controller) {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->dnsController = std::move(controller);
}

void SessionManager::setNetworkStateReconciler(std::shared_ptr<NetworkStateReconciler> reconciler) {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->reconciler = std::move(reconciler);
}

void SessionManager::publishDesiredTunnelStates() {
    std::shared_ptr<NetworkStateReconciler> reconciler;
    std::vector<std::pair<std::string, DesiredTunnelState>> states;

    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        reconciler = impl_->reconciler;
        if (!reconciler) {
            return;
        }

        for (const auto& [sessionId, session] : impl_->sessions) {
            if (!session) {
                continue;
            }

            const auto info = session->tunnelInfo();

            DesiredTunnelState state;
            state.sessionId = sessionId;
            state.sessionName = session->profileId();
            state.interfaceName = info.interfaceName;
            state.fullTunnel = info.rerouteGateway;

            for (const auto& route : info.routes) {
                Subnet subnet;
                if (parseSubnet(route, &subnet)) {
                    state.subnets.push_back(subnet);
                }
            }

            // Системный DNS принадлежит только одному туннелю: в слот
            // попадают адреса владельца слота.
            if (impl_->dnsOwnerId == sessionId && impl_->globalDnsSlot) {
                state.ownsSystemDns = true;
                state.dnsServers = info.dnsServers;
            }

            states.emplace_back(sessionId, state);
        }
    }

    // Сверка применяется вне мьютека реестра: она обращается к системе.
    for (const auto& [sessionId, state] : states) {
        reconciler->setDesiredState(state);
    }
}

ReconcileReport SessionManager::reconcileNetworkState() {
    std::shared_ptr<NetworkStateReconciler> reconciler;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        reconciler = impl_->reconciler;
    }

    ReconcileReport report;
    if (!reconciler) {
        report.ok = false;
        report.action = ReconcileAction::Failed;
        report.reason = "сверка состояния сети не настроена";
        return report;
    }

    publishDesiredTunnelStates();
    return reconciler->reconcile();
}

std::vector<ShutdownPlanEntry> SessionManager::shutdownPlan() const {
    std::vector<ShutdownPlanEntry> entries;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        entries = impl_->collectShutdownEntries();
    }
    return buildShutdownPlan(std::move(entries));
}

std::vector<ShutdownPlanEntry> SessionManager::stopAllOrdered() {
    std::map<std::string, std::shared_ptr<Session>> sessions;
    std::vector<ShutdownPlanEntry> plan;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        plan = buildShutdownPlan(impl_->collectShutdownEntries());
        sessions = impl_->sessions;
        impl_->sessions.clear();
        impl_->routePlans.clear();
        impl_->sessionOrder.clear();
        impl_->dnsOwnerId.clear();
    }

    for (std::size_t index = 0; index < plan.size(); ++index) {
        const auto& entry = plan[index];
        const auto it = sessions.find(entry.sessionId);
        if (it == sessions.end()) {
            continue;
        }

        // stop() блокируется до завершения потока подключения, поэтому
        // вызывается вне мьютека реестра.
        it->second->stop();

        // Маршруты сессии снимаются сразу: они не должны остаться без
        // владельца, пока работают другие туннели.
        releaseSessionRoutes(entry.sessionId);

        // Владелец системного DNS отключается последним в своей группе, но
        // если после него остаются туннели, слот DNS им передаётся.
        if (entry.ownsSystemDns) {
            std::string nextOwner;
            for (std::size_t rest = index + 1; rest < plan.size(); ++rest) {
                if (plan[rest].fullTunnel) {
                    nextOwner = plan[rest].sessionId;
                    break;
                }
            }
            if (nextOwner.empty()) {
                for (std::size_t rest = index + 1; rest < plan.size(); ++rest) {
                    nextOwner = plan[rest].sessionId;
                    break;
                }
            }

            const auto next = sessions.find(nextOwner);
            if (next != sessions.end()) {
                impl_->applyDnsOfSession(next->second);
            }
        }
    }

    return plan;
}

void SessionManager::stopAll() {
    stopAllOrdered();
}

std::vector<SessionState> SessionManager::sessionStates() const {
    std::vector<std::shared_ptr<Session>> sessions;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        sessions.reserve(impl_->sessions.size());
        for (const auto& [id, session] : impl_->sessions) {
            sessions.push_back(session);
        }
    }

    std::vector<SessionState> states;
    states.reserve(sessions.size());
    for (const auto& session : sessions) {
        states.push_back(session->state());
    }
    return states;
}

std::shared_ptr<Session> SessionManager::session(const std::string& sessionId) const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    const auto it = impl_->sessions.find(sessionId);
    if (it == impl_->sessions.end()) {
        return nullptr;
    }
    return it->second;
}

SessionManager::DnsState SessionManager::dnsState() const {
    DnsState state;
    state.ownership = macdns::ownershipState();
    state.conflict = macdns::conflictDetected();
    state.applied = macdns::isApplied();
    return state;
}

std::vector<std::pair<std::string, std::shared_ptr<Session>>> SessionManager::sessions() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    std::vector<std::pair<std::string, std::shared_ptr<Session>>> result;
    result.reserve(impl_->sessions.size());
    for (const auto& [id, session] : impl_->sessions) {
        result.emplace_back(id, session);
    }
    return result;
}

} // namespace zae::core
