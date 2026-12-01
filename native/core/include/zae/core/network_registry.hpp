// Единый реестр сетевого состояния.
//
// Реестр — единственная точка, через которую соединения могут менять
// глобальное сетевое состояние: маршруты и системный DNS. За каждым
// ресурсом закреплён владелец-сессия, поэтому при завершении соединения
// снимаются только его собственные ресурсы, а чужие не затрагиваются.
//
// Реестр состоит из трёх частей:
//   * реестр (этот класс) — владение ресурсами, разрешение конфликтов,
//     выбор владельца системного DNS;
//   * backend — платформенные операции (маршруты и DNS операционной
//     системы); на macOS это MacNetworkBackend, в тестах — подставная
//     реализация, которая не трогает состояние системы;
//   * хранилище состояния — файл, который позволяет после аварийного
//     завершения процесса найти осиротевшие ресурсы и вернуть систему
//     к снимку.
//
// Снимок исходных маршрутов и DNS снимается один раз — перед первым
// изменением сетевого состояния. Он сохраняется в хранилище и
// применяется при следующем запуске процесса.

#pragma once

#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "zae/core/config_validator.hpp"

namespace zae::core {

/// Соединение-владелец сетевых ресурсов.
struct SessionOwner {
    /// Идентификатор сессии. Уникален в пределах процесса.
    std::string id;

    /// Отображаемое имя соединения.
    ///
    /// Имя попадает в сообщение об ошибке конфликта: пользователь должен
    /// видеть, какое именно соединение мешает другому.
    std::string name;
};

/// Маршрут, запрашиваемый соединением.
struct RouteResource {
    /// Текстовое представление префикса: «default» или «10.0.0.0/8».
    std::string prefix;

    /// Разобранный префикс — используется для проверки пересечений.
    Subnet subnet;

    /// Признак маршрута по умолчанию (полный туннель).
    bool defaultRoute = false;

    /// Интерфейс, через который идёт трафик (если известен).
    std::string interface;

    /// Шлюз маршрута (если известен).
    std::string gateway;
};

/// Тип сетевого ресурса.
enum class ResourceKind {
    /// Маршрут.
    Route,
    /// DNS-серверы соединения.
    Dns,
};

/// Сетевой ресурс с закреплённым владельцем.
struct OwnedResource {
    /// Тип ресурса.
    ResourceKind kind = ResourceKind::Route;

    /// Идентификатор владельца-сессии.
    std::string ownerId;

    /// Отображаемое имя владельца.
    std::string ownerName;

    /// Маршрут (для ResourceKind::Route).
    RouteResource route;

    /// DNS-серверы (для ResourceKind::Dns).
    std::vector<std::string> dnsServers;

    /// Признак того, что DNS применён системно.
    ///
    /// Системный DNS применяет только основное соединение: у остальных
    /// ресурс зарегистрирован, но в систему не попадает.
    bool systemApplied = false;
};

/// Снимок исходного сетевого состояния.
struct NetworkSnapshot {
    /// Признак того, что снимок снят.
    bool valid = false;

    /// Маршруты в исходном виде: префикс и интерфейс.
    std::vector<std::pair<std::string, std::string>> routes;

    /// Исходные DNS-серверы системы.
    std::vector<std::string> dnsServers;
};

/// Результат операции реестра.
struct RegistryResult {
    /// Признак успеха.
    bool ok = false;

    /// Признак того, что изменение применено к системе.
    ///
    /// Для DNS это false у дополнительных соединений: их адреса
    /// зарегистрированы, но системно не применяются.
    bool applied = false;

    /// Описание ошибки (при ok == false).
    std::string error;

    /// Идентификатор соединения, чей ресурс вызвал конфликт.
    std::string conflictOwnerId;

    /// Отображаемое имя соединения, чей ресурс вызвал конфликт.
    std::string conflictOwnerName;
};

/// Платформенные операции реестра.
///
/// Реестр не знает, как устроена система: он только решает, кто чем
/// владеет, а изменения делегирует backend'у.
class NetworkStateBackend {
  public:
    virtual ~NetworkStateBackend() = default;

    /// Применяет маршрут.
    virtual bool applyRoute(const RouteResource& route, std::string* error) = 0;

    /// Снимает маршрут.
    virtual bool removeRoute(const RouteResource& route, std::string* error) = 0;

    /// Применяет системный DNS.
    virtual bool applyDns(const std::vector<std::string>& servers, std::string* error) = 0;

    /// Возвращает DNS к состоянию, зафиксированному в снимке.
    virtual bool restoreDns(const std::vector<std::string>& snapshotServers, std::string* error) = 0;

    /// Снимает снимок текущего состояния системы.
    virtual bool captureSnapshot(NetworkSnapshot* snapshot, std::string* error) = 0;

    /// Возвращает состояние системы к снимку.
    ///
    /// Снимает осиротевшие маршруты и возвращает DNS к исходному.
    virtual bool applySnapshot(const NetworkSnapshot& snapshot, std::string* error) = 0;
};

/// Хранилище состояния реестра.
///
/// Файл нужен для восстановления после аварийного завершения процесса:
/// он хранит снимок и список применённых ресурсов, по которым на
/// следующем запуске находятся осиротевшие маршруты и DNS.
class NetworkStateStore {
  public:
    virtual ~NetworkStateStore() = default;

    /// Сохраняет снимок и список ресурсов.
    virtual bool save(const NetworkSnapshot& snapshot,
                      const std::vector<OwnedResource>& resources,
                      std::string* error) = 0;

    /// Загружает снимок и список ресурсов.
    ///
    /// Если состояния нет, возвращает false без ошибки.
    virtual bool load(NetworkSnapshot* snapshot,
                      std::vector<OwnedResource>* resources,
                      std::string* error) = 0;

    /// Удаляет сохранённое состояние.
    virtual bool clear(std::string* error) = 0;

    /// Признак того, что состояние сохранено.
    virtual bool exists() const = 0;
};

/// Создаёт хранилище состояния в файле.
///
/// Путь по умолчанию — /var/run/zae/network-state: помощник работает
/// с правами root, а каталог доступен только ему.
std::shared_ptr<NetworkStateStore> makeFileStateStore(const std::string& path);

/// Создаёт хранилище состояния в памяти.
///
/// Используется в тестах: состояние не попадает на диск.
std::shared_ptr<NetworkStateStore> makeMemoryStateStore();

/// Единый владелец сетевого состояния.
///
/// Потокобезопасен: обращения идут из потоков соединений и из потока
/// интерфейса.
class NetworkRegistry {
  public:
    /// Создаёт реестр.
    ///
    /// Хранилище необязательно: без него реестр не сможет восстановить
    /// состояние после аварийного завершения процесса.
    explicit NetworkRegistry(std::shared_ptr<NetworkStateBackend> backend,
                             std::shared_ptr<NetworkStateStore> store = nullptr);
    ~NetworkRegistry();

    NetworkRegistry(const NetworkRegistry&) = delete;
    NetworkRegistry& operator=(const NetworkRegistry&) = delete;

    /// Восстанавливает состояние после аварийного завершения процесса.
    ///
    /// Осиротевшие маршруты снимаются, DNS возвращается к снимку, а
    /// состояние системы приводится к снимку. После восстановления список
    /// ресурсов очищается: снимок остаётся, ведь состояние системы ему
    /// соответствует.
    ///
    /// Возвращает true, если восстановление не потребовалось или прошло
    /// успешно.
    bool recover(RegistryResult* result);

    /// Регистрирует соединение-владельца.
    ///
    /// Повторная регистрация обновляет отображаемое имя.
    void registerSession(const SessionOwner& owner);

    /// Убирает регистрацию соединения (без снятия ресурсов).
    void unregisterSession(const std::string& sessionId);

    /// Назначает основное соединение — владельца системного DNS.
    ///
    /// Если прежний владелец DNS применялся системно, его настройки
    /// возвращаются к снимку. Настройки нового владельца применяются
    /// только его собственным запросом applyDns().
    void setPrimarySession(const std::string& sessionId);

    /// Идентификатор основного соединения (пустая строка, если его нет).
    std::string primarySession() const;

    /// Запрашивает маршрут для соединения.
    ///
    /// Возвращает false, если префикс занят другим соединением: в error
    /// записывается описание конфликта с именем конфликтующего соединения.
    /// В этом случае маршрут не применяется.
    bool applyRoute(const std::string& sessionId, const RouteResource& route, RegistryResult* result);

    /// Запрашивает системный DNS для соединения.
    ///
    /// DNS применяется системно только для основного соединения: для
    /// остальных result->applied равен false, а система остаётся без
    /// изменений.
    bool applyDns(const std::string& sessionId,
                  const std::vector<std::string>& servers,
                  RegistryResult* result);

    /// Снимает ресурсы соединения.
    ///
    /// Снимаются только ресурсы этого соединения: маршруты и DNS других
    /// соединений остаются в силе. Если соединение было основным, DNS
    /// возвращается к снимку.
    bool releaseSession(const std::string& sessionId, RegistryResult* result);

    /// Список ресурсов с их владельцами (для диагностики).
    std::vector<OwnedResource> resources() const;

    /// Признак того, что снимок уже снят.
    bool hasSnapshot() const;

    /// Текущий снимок исходного состояния.
    NetworkSnapshot snapshot() const;

    /// Текстовое описание владения ресурсами (для журналов).
    std::string describe() const;

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

/// Разбирает префикс маршрута («default» или «10.0.0.0/8»).
///
/// Возвращает false, если префикс не разбирается.
bool parseRoutePrefix(const std::string& prefix, RouteResource* route);

} // namespace zae::core
