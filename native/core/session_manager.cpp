// Реестр VPN-сессий.
//
// Менеджер владеет сессиями и защищает реестр мьютексом: к сессиям
// обращаются как поток подключения (события), так и потоки интерфейса
// (UI запрашивает состояние и останавливает туннель).

#include "zae/core/mac_dns.hpp"
#include "zae/core/session_manager.hpp"

#include "zae/core/config_validator.hpp"

#include <atomic>
#include <utility>

namespace zae::core {

struct SessionManager::Impl {
    mutable std::mutex mutex;
    std::map<std::string, std::shared_ptr<Session>> sessions;
    /// Маршрутные планы активных сессий — по идентификатору сессии.
    std::map<std::string, RoutePlan> routePlans;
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
    std::atomic<std::uint64_t> counter{0};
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

} // namespace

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
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        const auto it = impl_->sessions.find(sessionId);
        if (it == impl_->sessions.end()) {
            return;
        }
        session = it->second;
        impl_->sessions.erase(it);
        impl_->routePlans.erase(sessionId);
        if (impl_->dnsOwnerId == sessionId) {
            // Владелец системного DNS остановлен: слот освобождается, его
            // сможет занять следующее соединение.
            impl_->dnsOwnerId.clear();
        }
    }

    // stop() блокируется до завершения потока подключения, поэтому
    // вызывается вне мьютека реестра.
    session->stop();
}

void SessionManager::stopAll() {
    std::vector<std::shared_ptr<Session>> sessions;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        sessions.reserve(impl_->sessions.size());
        for (auto& [id, session] : impl_->sessions) {
            sessions.push_back(session);
        }
        impl_->sessions.clear();
        impl_->routePlans.clear();
        impl_->dnsOwnerId.clear();
    }

    for (auto& session : sessions) {
        session->stop();
    }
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
