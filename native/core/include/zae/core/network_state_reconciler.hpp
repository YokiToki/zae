// Сверка желаемого и фактического состояния сети.
//
// Смена сети (переход между Wi-Fi и Ethernet, подключение к другой точке
// доступа, засыпание ноутбука) сбрасывает маршруты и DNS, которые поставил
// туннель. После смены сети туннель надо пересогласовать с системой:
// маршруты вернуть, DNS применить заново.
//
// Компонент построен как чистая логика: вход — снимок состояния сети
// (интерфейс, маршрут по умолчанию, DNS) и желаемое состояние туннелей,
// выход — решение: пересогласовать, восстановить или сообщить ошибку с
// понятной причиной. Благодаря этому правила проверяются в тестах без
// реальной сети.
//
// Решения принимаются по правилам:
//   * если интерфейс туннеля исчез после смены сети — восстановиться нельзя,
//     возвращается ошибка с понятной причиной;
//   * если маршруты туннеля пропали из таблицы маршрутизации — их нужно
//     пересоздать;
//   * если DNS системы не совпадает с DNS туннеля — его нужно применить
//     заново;
//   * если слот DNS держит посторонний клиент — DNS не трогается: это
//     конфликт, а не поломка, туннель продолжает работать.

#pragma once

#include <chrono>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <utility>
#include <vector>

#include "zae/core/config_validator.hpp"
#include "zae/core/dns_manager.hpp"
#include "zae/core/route_manager.hpp"

namespace zae::core {

/// Снимок состояния сети.
struct NetworkStateSnapshot {
    /// Признак того, что снимок снят.
    bool valid = false;

    /// Интерфейс основной сети (Wi-Fi или Ethernet).
    std::string primaryInterface;

    /// Интерфейс маршрута по умолчанию.
    std::string defaultRouteInterface;

    /// Шлюз маршрута по умолчанию.
    std::string defaultRouteGateway;

    /// Признак того, что маршрут по умолчанию найден.
    bool defaultRouteValid = false;

    /// Адреса DNS, которые система применяет сейчас.
    std::vector<std::string> dnsServers;

    /// Маршруты системы: префикс и интерфейс.
    std::vector<std::pair<std::string, std::string>> routes;

    /// Интерфейсы, присутствующие в системе.
    ///
    /// После смены сети интерфейс туннеля может остаться на месте, но его
    /// маршруты пропасть из таблицы маршрутизации. Поэтому наличие
    /// интерфейса проверяется по этому списку, а не по таблице маршрутов.
    std::vector<std::string> interfaces;
};

/// Желаемое состояние туннеля.
///
/// Описывает, что туннель должен иметь в системе после применения.
struct DesiredTunnelState {
    /// Идентификатор сессии.
    std::string sessionId;

    /// Отображаемое имя соединения.
    std::string sessionName;

    /// Признак полного туннеля (маршрут по умолчанию).
    bool fullTunnel = false;

    /// Подсети, которые туннель забирает в себя.
    std::vector<Subnet> subnets;

    /// Адреса DNS, которые туннель объявил.
    std::vector<std::string> dnsServers;

    /// Имя интерфейса туннеля (utunN).
    std::string interfaceName;

    /// Владеет ли туннель системным DNS.
    bool ownsSystemDns = false;
};

/// Решение по результатам сверки.
enum class ReconcileAction {
    /// Состояния совпадают: ничего делать не нужно.
    None,
    /// Маршруты туннеля нужно пересоздать.
    ReapplyRoutes,
    /// DNS туннеля нужно применить заново.
    ReapplyDns,
    /// Нужно пересоздать и маршруты, и DNS.
    ReapplyAll,
    /// Восстановиться нельзя: указана причина.
    Failed,
};

/// Отчёт о сверке.
struct ReconcileReport {
    /// Признак того, что сверка завершилась без поломки.
    ///
    /// Значение false означает, что восстановиться не удалось; причина
    /// указана в reason.
    bool ok = true;

    /// Принятое решение.
    ReconcileAction action = ReconcileAction::None;

    /// Понятное описание: что сделано или почему не получилось.
    std::string reason;

    /// Сессии, которых коснулась сверка.
    std::vector<std::string> affectedSessions;

    /// Признак конфликта за системный DNS с посторонним клиентом.
    bool dnsConflict = false;

    /// Конфликты маршрутов, обнаруженные при сверке.
    std::vector<RouteConflict> routeConflicts;
};

/// Источник снимка состояния сети.
class NetworkStateProvider {
  public:
    virtual ~NetworkStateProvider() = default;

    /// Снимает текущее состояние сети.
    virtual bool capture(NetworkStateSnapshot* snapshot, std::string* error) = 0;
};

/// Сверка желаемого и фактического состояния сети.
class NetworkStateReconciler {
  public:
    /// Создаёт сверку.
    ///
    /// Источник состояния нужен для метода reconcile() без снимка; менеджер
    /// маршрутов и менеджер DNS — для применения решений.
    NetworkStateReconciler(std::shared_ptr<NetworkStateProvider> provider,
                           std::shared_ptr<RouteManager> routes,
                           std::shared_ptr<DnsManager> dns);
    ~NetworkStateReconciler();

    NetworkStateReconciler(const NetworkStateReconciler&) = delete;
    NetworkStateReconciler& operator=(const NetworkStateReconciler&) = delete;

    /// Задаёт желаемое состояние туннеля.
    void setDesiredState(const DesiredTunnelState& state);

    /// Убирает желаемое состояние туннеля.
    void removeDesiredState(const std::string& sessionId);

    /// Желаемые состояния всех туннелей.
    std::vector<DesiredTunnelState> desiredStates() const;

    /// Сверяет желаемое состояние с фактическим, ничего не меняя.
    ///
    /// Метод чистый: он только вычисляет решение.
    ReconcileReport compare(const NetworkStateSnapshot& actual) const;

    /// Сверяет и приводит систему к желаемому состоянию.
    ReconcileReport reconcile(const NetworkStateSnapshot& actual);

    /// Считывает состояние через источник и сверяет.
    ReconcileReport reconcile();

    /// Источник состояния сети, с которым работает сверка.
    ///
    /// Нужен наблюдателю за сменой сети: он опрашивает тот же источник.
    std::shared_ptr<NetworkStateProvider> provider() const;

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

/// Наблюдатель за сменой сети.
///
/// Опросяет источник состояния с заданным интервалом и сообщает о смене
/// сети: интерфейс основной сети или маршрут по умолчанию поменялись
/// местами. Наблюдатель нужен там, где туннели живут дольше, чем один
/// сетевой сеанс.
class NetworkChangeWatcher {
  public:
    /// Обработчик смены сети.
    using Handler = std::function<void(const NetworkStateSnapshot&)>;

    /// Создаёт наблюдателя.
    NetworkChangeWatcher(std::shared_ptr<NetworkStateProvider> provider, Handler handler);
    ~NetworkChangeWatcher();

    NetworkChangeWatcher(const NetworkChangeWatcher&) = delete;
    NetworkChangeWatcher& operator=(const NetworkChangeWatcher&) = delete;

    /// Запускает наблюдение.
    bool start(std::chrono::milliseconds interval, std::string* error);

    /// Останавливает наблюдение.
    void stop();

    /// Признак того, что наблюдение идёт.
    bool running() const;

    /// Проверяет состояние один раз и сообщает о смене, если она была.
    ///
    /// Метод нужен тестам: он позволяет проверить реакцию на смену сети без
    /// ожидания таймера.
    bool poll();

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace zae::core
