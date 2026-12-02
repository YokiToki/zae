// Менеджер маршрутов туннелей.
//
// Менеджер не меняет состояние системы сам: он решает, кто каким маршрутом
// владеет, а изменения делегирует платформенному слою. Так правила
// владения и разрешения конфликтов проверяются в тестах без привилегий и
// без реального изменения сети.
//
// Ключевое правило: чужое не трогаем. Конфликтующий маршрут не снимается и
// не перезаписывается — конфликт обнаруживается и возвращается вызывающему
// коду понятным описанием, чтобы вызывающий мог исключить этот маршрут из
// применения и оставить чужой туннель работающим.

#include "zae/core/route_manager.hpp"

#include <algorithm>
#include <cstdint>
#include <sstream>
#include <utility>

namespace zae::core {
namespace {

/// Состояние соединения в менеджере.
struct SessionEntry {
    /// Отображаемое имя соединения.
    std::string name;

    /// Маршруты соединения в порядке добавления.
    std::vector<RouteClaim> routes;

    /// Порядковый номер регистрации: он делает выбор конфликтующего
    /// соединения детерминированным.
    std::uint64_t order = 0;
};

} // namespace

bool routesConflict(const RouteClaim& left, const RouteClaim& right) {
    if (left.defaultRoute || right.defaultRoute) {
        return left.defaultRoute && right.defaultRoute;
    }
    return left.subnet.overlaps(right.subnet);
}

bool parseTunnelRoute(const std::string& prefix, RouteClaim* route) {
    if (!route || prefix.empty()) {
        return false;
    }

    if (prefix == "default" || prefix == "0.0.0.0/0") {
        route->prefix = "default";
        route->defaultRoute = true;
        route->subnet = Subnet{0, 0};
        return true;
    }

    Subnet subnet;
    if (!parseSubnet(prefix, &subnet)) {
        return false;
    }

    route->prefix = subnet.toString();
    route->defaultRoute = false;
    route->subnet = subnet;
    return true;
}

struct RouteManager::Impl {
    mutable std::mutex mutex;
    std::shared_ptr<RouteApplier> applier;

    /// Соединения-владельцы.
    std::vector<std::pair<std::string, SessionEntry>> sessions;

    /// Счётчик регистрации.
    std::uint64_t counter = 0;

    /// Ищет соединение по идентификатору.
    SessionEntry* find(const std::string& sessionId) {
        for (auto& [id, entry] : sessions) {
            if (id == sessionId) {
                return &entry;
            }
        }
        return nullptr;
    }

    /// Ищет соединение по идентификатору (без изменения состояния).
    const SessionEntry* find(const std::string& sessionId) const {
        for (const auto& [id, entry] : sessions) {
            if (id == sessionId) {
                return &entry;
            }
        }
        return nullptr;
    }

    /// Ищет конфликт заявленного маршрута с маршрутами чужих сессий.
    ///
    /// Выбор детерминирован: среди конфликтующих выбирается соединение,
    /// зарегистрированное раньше (при равенстве — с меньшим идентификатором).
    bool findConflict(const std::string& sessionId,
                      const RouteClaim& route,
                      RouteConflict* conflict) const {
        bool found = false;
        std::uint64_t bestOrder = 0;
        std::string bestId;

        for (const auto& [id, entry] : sessions) {
            if (id == sessionId) {
                continue;
            }

            for (const auto& owned : entry.routes) {
                if (!routesConflict(route, owned)) {
                    continue;
                }

                const bool better = !found || entry.order < bestOrder ||
                                    (entry.order == bestOrder && id < bestId);
                if (!better) {
                    break;
                }

                found = true;
                bestOrder = entry.order;
                bestId = id;

                if (conflict) {
                    conflict->prefix = route.prefix;
                    conflict->ownerId = id;
                    conflict->ownerName = entry.name;
                    conflict->reason = route.defaultRoute
                                           ? "маршрут по умолчанию уже занят соединением «" +
                                                 entry.name + "»"
                                           : "маршрут " + route.prefix +
                                                 " пересекается с маршрутом " + owned.prefix +
                                                 " соединения «" + entry.name + "»";
                }
                break;
            }
        }

        return found;
    }
};

RouteManager::RouteManager(std::shared_ptr<RouteApplier> applier)
    : impl_(std::make_unique<Impl>()) {
    impl_->applier = std::move(applier);
}

RouteManager::~RouteManager() = default;

void RouteManager::registerSession(const RouteOwner& owner) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    if (auto* entry = impl_->find(owner.id)) {
        entry->name = owner.name;
        return;
    }

    SessionEntry entry;
    entry.name = owner.name;
    entry.order = impl_->counter++;
    impl_->sessions.emplace_back(owner.id, std::move(entry));
}

void RouteManager::unregisterSession(const std::string& sessionId) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    for (auto it = impl_->sessions.begin(); it != impl_->sessions.end(); ++it) {
        if (it->first == sessionId) {
            impl_->sessions.erase(it);
            return;
        }
    }
}

bool RouteManager::addRoute(const std::string& sessionId,
                            const RouteClaim& route,
                            RouteOpResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RouteOpResult local;

    auto* entry = impl_->find(sessionId);
    if (!entry) {
        local.error = "соединение не зарегистрировано в менеджере маршрутов: " + sessionId;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Проверка конфликта выполняется до изменения состояния системы:
    // занятый префикс остаётся нетронутым.
    RouteConflict conflict;
    if (impl_->findConflict(sessionId, route, &conflict)) {
        local.error = conflict.reason;
        local.conflict = conflict;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Свой маршрут, объявленный повторно, обновляется: дублей в учёте
    // не остаётся.
    for (auto& owned : entry->routes) {
        if (owned.prefix == route.prefix) {
            owned = route;
            local.ok = true;
            local.applied = true;
            if (result) {
                *result = local;
            }
            return true;
        }
    }

    if (impl_->applier) {
        std::string error;
        if (!impl_->applier->applyRoute(route, &error)) {
            local.error = error.empty() ? "не удалось применить маршрут " + route.prefix : error;
            if (result) {
                *result = local;
            }
            return false;
        }
        local.applied = true;
    }

    entry->routes.push_back(route);

    local.ok = true;
    if (result) {
        *result = local;
    }
    return true;
}

bool RouteManager::removeRoute(const std::string& sessionId,
                               const std::string& prefix,
                               RouteOpResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RouteOpResult local;

    auto* entry = impl_->find(sessionId);
    if (!entry) {
        local.error = "соединение не зарегистрировано в менеджере маршрутов: " + sessionId;
        if (result) {
            *result = local;
        }
        return false;
    }

    const auto it = std::find_if(entry->routes.begin(), entry->routes.end(),
                                 [&](const RouteClaim& route) {
                                     return route.prefix == prefix;
                                 });
    if (it == entry->routes.end()) {
        local.error = "маршрут не заявлен соединением: " + prefix;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Снимается только маршрут этой сессии: чужие маршруты в силе.
    if (impl_->applier) {
        std::string error;
        if (!impl_->applier->removeRoute(*it, &error)) {
            local.error = error.empty() ? "не удалось снять маршрут " + prefix : error;
            if (result) {
                *result = local;
            }
            return false;
        }
        local.applied = true;
    }

    entry->routes.erase(it);

    local.ok = true;
    if (result) {
        *result = local;
    }
    return true;
}

bool RouteManager::removeSessionRoutes(const std::string& sessionId, RouteOpResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RouteOpResult local;

    auto* entry = impl_->find(sessionId);
    if (!entry) {
        local.error = "соединение не зарегистрировано в менеджере маршрутов: " + sessionId;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Порядок снятия обратный порядку добавления: частные маршруты
    // снимаются раньше маршрута по умолчанию, чтобы маршрут по умолчанию
    // не остался без подписей.
    std::vector<RouteClaim> ordered = entry->routes;
    std::stable_sort(ordered.begin(), ordered.end(),
                     [](const RouteClaim& left, const RouteClaim& right) {
                         return static_cast<int>(left.defaultRoute) <
                                static_cast<int>(right.defaultRoute);
                     });

    for (const auto& route : ordered) {
        if (impl_->applier) {
            std::string error;
            if (!impl_->applier->removeRoute(route, &error)) {
                local.error = error.empty() ? "не удалось снять маршрут " + route.prefix : error;
                if (result) {
                    *result = local;
                }
                return false;
            }
        }
    }

    entry->routes.clear();

    local.ok = true;
    local.applied = impl_->applier != nullptr;
    if (result) {
        *result = local;
    }
    return true;
}

bool RouteManager::checkRoutes(const std::string& sessionId,
                               const std::vector<RouteClaim>& routes,
                               std::vector<RouteConflict>* conflicts) const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    bool clean = true;

    for (const auto& route : routes) {
        RouteConflict conflict;
        if (!impl_->findConflict(sessionId, route, &conflict)) {
            continue;
        }

        clean = false;
        if (conflicts) {
            conflicts->push_back(conflict);
        }
    }

    return clean;
}

bool RouteManager::hasDefaultRoute(const std::string& sessionId) const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    const auto* entry = impl_->find(sessionId);
    if (!entry) {
        return false;
    }

    for (const auto& route : entry->routes) {
        if (route.defaultRoute) {
            return true;
        }
    }
    return false;
}

std::vector<RouteClaim> RouteManager::sessionRoutes(const std::string& sessionId) const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    const auto* entry = impl_->find(sessionId);
    if (!entry) {
        return {};
    }
    return entry->routes;
}

std::vector<OwnedRoute> RouteManager::routes() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    std::vector<OwnedRoute> result;
    for (const auto& [id, entry] : impl_->sessions) {
        for (const auto& route : entry.routes) {
            OwnedRoute owned;
            owned.owner.id = id;
            owned.owner.name = entry.name;
            owned.route = route;
            result.push_back(std::move(owned));
        }
    }
    return result;
}

std::string RouteManager::describe() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    std::ostringstream stream;
    for (const auto& [id, entry] : impl_->sessions) {
        stream << "; " << id << " (" << entry.name << "): маршрутов " << entry.routes.size();
    }
    return stream.str();
}

PushRouteDecision decidePushRoutes(const std::string& sessionId,
                                   const std::vector<RouteClaim>& pushRoutes,
                                   const RouteManager& ledger) {
    PushRouteDecision decision;

    for (const auto& route : pushRoutes) {
        std::vector<RouteConflict> conflicts;
        if (ledger.checkRoutes(sessionId, {route}, &conflicts) || conflicts.empty()) {
            // Конфликта нет: маршрут можно применять.
            decision.allowed.push_back(route);
            continue;
        }

        // Конфликт с чужим туннелем: маршрут не применяется, чужой маршрут
        // остаётся в силе, туннель продолжает работать.
        for (const auto& conflict : conflicts) {
            decision.conflicts.push_back(conflict);
            decision.warnings.push_back(conflict.reason);
        }

        if (route.defaultRoute) {
            // Маршрут по умолчанию занят другим туннелем: перехват всего
            // трафика выполнять нельзя, иначе работающий туннель потерял бы
            // связь. Туннель остаётся рабочим.
            decision.defaultRouteBlocked = true;
        }
    }

    return decision;
}

std::shared_ptr<RouteManager> globalRouteManager() {
    // Учёт глобальный: маршруты применяют разные компоненты (менеджер
    // сессий и платформенный адаптер), и они должны видеть маршруты друг
    // друга.
    static std::shared_ptr<RouteManager> instance = std::make_shared<RouteManager>();
    return instance;
}

} // namespace zae::core
