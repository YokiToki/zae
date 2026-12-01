// Единый реестр сетевого состояния.
//
// Реестр не меняет состояние системы сам: он решает, кто каким ресурсом
// владеет, а изменения делегирует backend'у. Так правила владения можно
// проверять в тестах без привилегий и без реального изменения сети.
//
// Ключевые правила:
//   * маршрут применяется только если его префикс не занят другим
//     соединением; в конфликте называется конфликтующее соединение;
//   * снимаются только ресурсы завершаемого соединения;
//   * системный DNS применяет только основное соединение;
//   * снимок исходного состояния снимается один раз — перед первым
//     изменением, и переживает аварийное завершение процесса.

#include "zae/core/network_registry.hpp"

#include <algorithm>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <map>
#include <mutex>
#include <sstream>
#include <utility>

namespace zae::core {
namespace {

/// Версия формата файла состояния.
constexpr int kStateFileVersion = 1;

/// Разбирает адрес IPv4 в сетевом порядке (как в config_validator).
bool parseIpv4(const std::string& text, std::uint32_t& result) {
    std::uint32_t value = 0;
    int octet = 0;
    std::size_t digits = 0;

    for (const char c : text) {
        if (c == '.') {
            if (digits == 0 || octet > 255) {
                return false;
            }
            value = (value << 8) | static_cast<std::uint32_t>(octet);
            octet = 0;
            digits = 0;
            continue;
        }
        if (c < '0' || c > '9') {
            return false;
        }
        if (++digits > 3) {
            return false;
        }
        octet = octet * 10 + (c - '0');
    }

    if (digits == 0 || octet > 255) {
        return false;
    }
    value = (value << 8) | static_cast<std::uint32_t>(octet);
    result = value;
    return true;
}

/// Разбирает длину префикса.
bool parsePrefixLength(const std::string& text, int& prefixLength) {
    if (text.empty()) {
        return false;
    }

    int value = 0;
    for (const char c : text) {
        if (c < '0' || c > '9') {
            return false;
        }
        value = value * 10 + (c - '0');
        if (value > 32) {
            return false;
        }
    }
    prefixLength = value;
    return true;
}

/// Признак того, что символ — шестнадцатеричная цифра.
bool isHexDigit(char c) {
    return (c >= '0' && c <= '9') || (c >= 'A' && c <= 'F') || (c >= 'a' && c <= 'f');
}

/// Экранирует пробелы и переводы строк в имени ресурса.
///
/// Символ заменяется на %XX в шестнадцатеричном виде: пробел — %20,
/// перевод строки — %0A.
std::string encodeField(const std::string& value) {
    static const char* kHexDigits = "0123456789ABCDEF";

    std::string result;
    result.reserve(value.size());
    for (const char c : value) {
        if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '%') {
            const auto byte = static_cast<unsigned char>(c);
            result += '%';
            result += kHexDigits[(byte >> 4) & 0x0F];
            result += kHexDigits[byte & 0x0F];
        } else {
            result += c;
        }
    }
    return result;
}

/// Обратное преобразование поля.
std::string decodeField(const std::string& value) {
    std::string result;
    result.reserve(value.size());
    for (std::size_t i = 0; i < value.size(); ++i) {
        if (value[i] != '%') {
            result += value[i];
            continue;
        }
        if (i + 2 >= value.size()) {
            result += value[i];
            continue;
        }
        const std::string code = value.substr(i + 1, 2);
        if (!isHexDigit(code[0]) || !isHexDigit(code[1])) {
            // Некорректная escape-последовательность: символ оставляется
            // как есть, файл состояния не должен приводить к падению.
            result += value[i];
            continue;
        }
        result += static_cast<char>(std::stoi(code, nullptr, 16));
        i += 2;
    }
    return result;
}

/// Склеивает список серверов в одну строку.
std::string joinServers(const std::vector<std::string>& servers) {
    std::string result;
    for (const auto& server : servers) {
        if (!result.empty()) {
            result += ',';
        }
        result += server;
    }
    return result;
}

/// Разбирает список серверов.
std::vector<std::string> splitServers(const std::string& text) {
    std::vector<std::string> result;
    std::istringstream stream(text);
    std::string item;
    while (std::getline(stream, item, ',')) {
        if (!item.empty()) {
            result.push_back(item);
        }
    }
    return result;
}

} // namespace

bool parseRoutePrefix(const std::string& prefix, RouteResource* route) {
    if (!route) {
        return false;
    }

    if (prefix.empty()) {
        return false;
    }

    if (prefix == "default" || prefix == "0.0.0.0/0") {
        route->prefix = "default";
        route->defaultRoute = true;
        route->subnet.address = 0;
        route->subnet.prefixLength = 0;
        return true;
    }

    const auto slash = prefix.find('/');
    if (slash == std::string::npos) {
        return false;
    }

    std::uint32_t address = 0;
    if (!parseIpv4(prefix.substr(0, slash), address)) {
        return false;
    }

    int length = 0;
    if (!parsePrefixLength(prefix.substr(slash + 1), length)) {
        return false;
    }

    route->prefix = prefix;
    route->defaultRoute = false;
    route->subnet.address = address;
    route->subnet.prefixLength = length;
    return true;
}

// --- Хранилище состояния в файле --------------------------------------------

namespace {

/// Хранилище состояния в файле.
///
/// Файл нужен для восстановления после аварийного завершения процесса:
/// в нём лежат снимок исходного состояния и список ресурсов, которые
/// реестр успел применить.
class FileStateStore final : public NetworkStateStore {
  public:
    explicit FileStateStore(std::string path)
        : path_(std::move(path)) {
    }

    bool save(const NetworkSnapshot& snapshot,
              const std::vector<OwnedResource>& resources,
              std::string* error) override {
        std::ostringstream stream;
        stream << "zae-network-state " << kStateFileVersion << '\n';

        for (const auto& server : snapshot.dnsServers) {
            stream << "snapshot-dns " << server << '\n';
        }
        for (const auto& [prefix, iface] : snapshot.routes) {
            stream << "snapshot-route " << prefix << ' ' << iface << '\n';
        }

        for (const auto& resource : resources) {
            if (resource.kind == ResourceKind::Route) {
                stream << "resource-route " << encodeField(resource.ownerId) << ' '
                       << encodeField(resource.ownerName) << ' ' << encodeField(resource.route.prefix) << ' '
                       << (resource.route.defaultRoute ? 1 : 0) << ' ' << encodeField(resource.route.interface)
                       << ' ' << encodeField(resource.route.gateway) << '\n';
            } else {
                stream << "resource-dns " << encodeField(resource.ownerId) << ' '
                       << encodeField(resource.ownerName) << ' ' << (resource.systemApplied ? 1 : 0) << ' '
                       << joinServers(resource.dnsServers) << '\n';
            }
        }

        // Запись идёт во временный файл: состояние не должно читаться
        // наполовину записанным.
        const std::string temporary = path_ + ".tmp";
        {
            std::ofstream file(temporary, std::ios::trunc);
            if (!file) {
                if (error) {
                    *error = "не удалось записать файл состояния " + temporary;
                }
                return false;
            }
            file << stream.str();
            if (!file) {
                if (error) {
                    *error = "не удалось записать файл состояния " + temporary;
                }
                return false;
            }
        }

        std::error_code code;
        std::filesystem::rename(temporary, path_, code);
        if (code) {
            if (error) {
                *error = "не удалось сохранить файл состояния " + path_ + ": " + code.message();
            }
            return false;
        }
        return true;
    }

    bool load(NetworkSnapshot* snapshot,
              std::vector<OwnedResource>* resources,
              std::string* error) override {
        (void)error;

        std::ifstream file(path_);
        if (!file) {
            return false;
        }

        std::string line;
        if (!std::getline(file, line)) {
            return false;
        }

        std::istringstream header(line);
        std::string marker;
        int version = 0;
        header >> marker >> version;
        if (marker != "zae-network-state" || version != kStateFileVersion) {
            return false;
        }

        NetworkSnapshot loaded;
        std::vector<OwnedResource> loadedResources;

        while (std::getline(file, line)) {
            std::istringstream row(line);
            std::string kind;
            row >> kind;
            if (kind.empty()) {
                continue;
            }

            if (kind == "snapshot-dns") {
                std::string server;
                row >> server;
                if (!server.empty()) {
                    loaded.dnsServers.push_back(server);
                }
            } else if (kind == "snapshot-route") {
                std::string prefix;
                std::string iface;
                row >> prefix >> iface;
                if (!prefix.empty()) {
                    loaded.routes.emplace_back(prefix, iface);
                }
            } else if (kind == "resource-route") {
                std::string ownerId;
                std::string ownerName;
                std::string prefix;
                int defaultRoute = 0;
                std::string iface;
                std::string gateway;
                row >> ownerId >> ownerName >> prefix >> defaultRoute >> iface >> gateway;

                OwnedResource resource;
                resource.kind = ResourceKind::Route;
                resource.ownerId = decodeField(ownerId);
                resource.ownerName = decodeField(ownerName);
                parseRoutePrefix(decodeField(prefix), &resource.route);
                resource.route.defaultRoute = defaultRoute == 1;
                resource.route.interface = decodeField(iface);
                resource.route.gateway = decodeField(gateway);
                loadedResources.push_back(std::move(resource));
            } else if (kind == "resource-dns") {
                std::string ownerId;
                std::string ownerName;
                int applied = 0;
                std::string servers;
                row >> ownerId >> ownerName >> applied;
                std::getline(row, servers);

                OwnedResource resource;
                resource.kind = ResourceKind::Dns;
                resource.ownerId = decodeField(ownerId);
                resource.ownerName = decodeField(ownerName);
                resource.systemApplied = applied == 1;
                resource.dnsServers = splitServers(servers);
                loadedResources.push_back(std::move(resource));
            }
        }

        loaded.valid = true;
        if (snapshot) {
            *snapshot = std::move(loaded);
        }
        if (resources) {
            *resources = std::move(loadedResources);
        }
        return true;
    }

    bool clear(std::string* error) override {
        std::error_code code;
        std::filesystem::remove(path_, code);
        if (code) {
            if (error) {
                *error = "не удалось удалить файл состояния " + path_ + ": " + code.message();
            }
            return false;
        }
        return true;
    }

    bool exists() const override {
        std::error_code code;
        return std::filesystem::exists(path_, code);
    }

  private:
    std::string path_;
};

/// Хранилище состояния в памяти.
///
/// Используется в тестах: состояние не попадает на диск, а снимок и
/// список ресурсов можно проверить без файловой системы.
class MemoryStateStore final : public NetworkStateStore {
  public:
    bool save(const NetworkSnapshot& snapshot,
              const std::vector<OwnedResource>& resources,
              std::string* error) override {
        (void)error;
        snapshot_ = snapshot;
        resources_ = resources;
        saved_ = true;
        return true;
    }

    bool load(NetworkSnapshot* snapshot,
              std::vector<OwnedResource>* resources,
              std::string* error) override {
        (void)error;
        if (!saved_) {
            return false;
        }
        if (snapshot) {
            *snapshot = snapshot_;
        }
        if (resources) {
            *resources = resources_;
        }
        return true;
    }

    bool clear(std::string* error) override {
        (void)error;
        saved_ = false;
        snapshot_ = NetworkSnapshot();
        resources_.clear();
        return true;
    }

    bool exists() const override {
        return saved_;
    }

  private:
    NetworkSnapshot snapshot_;
    std::vector<OwnedResource> resources_;
    bool saved_ = false;
};

} // namespace

std::shared_ptr<NetworkStateStore> makeFileStateStore(const std::string& path) {
    return std::make_shared<FileStateStore>(path);
}

std::shared_ptr<NetworkStateStore> makeMemoryStateStore() {
    return std::make_shared<MemoryStateStore>();
}

// --- Реестр -----------------------------------------------------------------

namespace {

/// Состояние соединения в реестре.
struct SessionEntry {
    /// Отображаемое имя соединения.
    std::string name;

    /// Маршруты соединения.
    std::vector<RouteResource> routes;

    /// Запрошенные DNS-серверы соединения.
    std::vector<std::string> dnsServers;

    /// Признак того, что DNS серверы применены системно.
    bool dnsApplied = false;

    /// Порядковый номер регистрации: он делает выбор конфликтующего
    /// соединения детерминированным.
    std::uint64_t order = 0;
};

} // namespace

struct NetworkRegistry::Impl {
    std::mutex mutex;
    std::shared_ptr<NetworkStateBackend> backend;
    std::shared_ptr<NetworkStateStore> store;

    /// Соединения-владельцы.
    std::map<std::string, SessionEntry> sessions;

    /// Идентификатор основного соединения — владельца системного DNS.
    std::string primaryId;

    /// Счётчик регистрации.
    std::uint64_t counter = 0;

    /// Снимок исходного состояния.
    NetworkSnapshot snapshot;

    /// Признак того, что снимок уже снят.
    bool snapshotTaken = false;

    /// Проверяет, что маршруты конфликтуют.
    ///
    /// Маршрут по умолчанию конфликтует только с другим маршрутом по
    /// умолчанию, обычные подсети — с пересекающимися подсетями.
    static bool routesConflict(const RouteResource& left, const RouteResource& right) {
        if (left.defaultRoute || right.defaultRoute) {
            return left.defaultRoute && right.defaultRoute;
        }
        return left.subnet.overlaps(right.subnet);
    }

    /// Ищет соединение, чей маршрут конфликтует с запрошенным.
    ///
    /// Выбор детерминирован: среди конфликтующих выбирается соединение,
    /// зарегистрированное раньше (при равенстве — с меньшим идентификатором).
    bool findConflict(const std::string& sessionId,
                      const RouteResource& route,
                      std::string* ownerId,
                      std::string* ownerName) const {
        bool found = false;
        std::uint64_t bestOrder = 0;
        std::string bestId;
        std::string bestName;

        for (const auto& [id, entry] : sessions) {
            if (id == sessionId) {
                continue;
            }

            bool conflicts = false;
            for (const auto& owned : entry.routes) {
                if (routesConflict(route, owned)) {
                    conflicts = true;
                    break;
                }
            }
            if (!conflicts) {
                continue;
            }

            // Детерминированный выбор: раньше зарегистрированное
            // соединение побеждает, при равенстве — меньший идентификатор.
            if (!found || entry.order < bestOrder ||
                (entry.order == bestOrder && id < bestId)) {
                found = true;
                bestOrder = entry.order;
                bestId = id;
                bestName = entry.name;
            }
        }

        if (!found) {
            return false;
        }
        if (ownerId) {
            *ownerId = bestId;
        }
        if (ownerName) {
            *ownerName = bestName;
        }
        return true;
    }

    /// Снимает снимок, если он ещё не снят.
    ///
    /// Снимок берётся один раз — перед первым изменением состояния.
    bool ensureSnapshot(std::string* error) {
        if (snapshotTaken) {
            return true;
        }
        if (!backend) {
            if (error) {
                *error = "отсутствует платформенный слой сети";
            }
            return false;
        }
        NetworkSnapshot captured;
        if (!backend->captureSnapshot(&captured, error)) {
            return false;
        }
        captured.valid = true;
        snapshot = std::move(captured);
        snapshotTaken = true;
        persist();
        return true;
    }

    /// Собирает список всех ресурсов с владельцами.
    std::vector<OwnedResource> collectResources() const {
        std::vector<OwnedResource> result;
        for (const auto& [id, entry] : sessions) {
            for (const auto& route : entry.routes) {
                OwnedResource resource;
                resource.kind = ResourceKind::Route;
                resource.ownerId = id;
                resource.ownerName = entry.name;
                resource.route = route;
                result.push_back(std::move(resource));
            }
            if (!entry.dnsServers.empty()) {
                OwnedResource resource;
                resource.kind = ResourceKind::Dns;
                resource.ownerId = id;
                resource.ownerName = entry.name;
                resource.dnsServers = entry.dnsServers;
                resource.systemApplied = entry.dnsApplied;
                result.push_back(std::move(resource));
            }
        }
        return result;
    }

    /// Сохраняет состояние в хранилище.
    void persist() {
        if (!store) {
            return;
        }
        std::string error;
        store->save(snapshot, collectResources(), &error);
    }
};

NetworkRegistry::NetworkRegistry(std::shared_ptr<NetworkStateBackend> backend,
                                 std::shared_ptr<NetworkStateStore> store)
    : impl_(std::make_unique<Impl>()) {
    impl_->backend = std::move(backend);
    impl_->store = std::move(store);
}

NetworkRegistry::~NetworkRegistry() = default;

bool NetworkRegistry::recover(RegistryResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RegistryResult local;
    if (!impl_->store) {
        local.ok = true;
        if (result) {
            *result = local;
        }
        return true;
    }

    NetworkSnapshot stored;
    std::vector<OwnedResource> resources;
    std::string error;
    if (!impl_->store->load(&stored, &resources, &error)) {
        local.ok = true;
        if (result) {
            *result = local;
        }
        return true;
    }

    if (!impl_->backend) {
        local.error = "отсутствует платформенный слой сети";
        if (result) {
            *result = local;
        }
        return false;
    }

    // Осиротевшие маршруты снимаются: их применял предыдущий процесс.
    for (const auto& resource : resources) {
        if (resource.kind != ResourceKind::Route) {
            continue;
        }
        std::string removeError;
        if (!impl_->backend->removeRoute(resource.route, &removeError)) {
            local.error = "не удалось снять осиротевший маршрут " + resource.route.prefix + ": " + removeError;
            if (result) {
                *result = local;
            }
            return false;
        }
    }

    // Состояние системы возвращается к снимку: DNS — к исходным
    // адресам, маршруты — к исходному набору.
    if (!impl_->backend->applySnapshot(stored, &error)) {
        local.error = "не удалось восстановить сетевое состояние: " + error;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Снимок сохраняется: текущее состояние ему соответствует, поэтому
    // следующее аварийное завершение восстанавливается тем же снимком.
    impl_->snapshot = stored;
    impl_->snapshotTaken = true;
    impl_->persist();

    local.ok = true;
    if (result) {
        *result = local;
    }
    return true;
}

void NetworkRegistry::registerSession(const SessionOwner& owner) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    const auto it = impl_->sessions.find(owner.id);
    if (it != impl_->sessions.end()) {
        it->second.name = owner.name;
        return;
    }

    SessionEntry entry;
    entry.name = owner.name;
    entry.order = impl_->counter++;
    impl_->sessions.emplace(owner.id, std::move(entry));
}

void NetworkRegistry::unregisterSession(const std::string& sessionId) {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    impl_->sessions.erase(sessionId);
    if (impl_->primaryId == sessionId) {
        impl_->primaryId.clear();
    }
    impl_->persist();
}

void NetworkRegistry::setPrimarySession(const std::string& sessionId) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    if (impl_->primaryId == sessionId) {
        return;
    }

    // Прежний владелец DNS отдаёт слот: его настройки возвращаются
    // к снимку, чтобы системный DNS соответствовал одному владельцу.
    const auto previous = impl_->sessions.find(impl_->primaryId);
    if (previous != impl_->sessions.end() && previous->second.dnsApplied) {
        previous->second.dnsApplied = false;
        std::string error;
        if (impl_->backend) {
            impl_->backend->restoreDns(impl_->snapshot.dnsServers, &error);
        }
    }

    impl_->primaryId = sessionId;

    // Новый владелец применяет свои серверы, если они уже запрошены.
    const auto next = impl_->sessions.find(sessionId);
    if (next != impl_->sessions.end() && !next->second.dnsServers.empty() && impl_->backend) {
        std::string error;
        if (impl_->backend->applyDns(next->second.dnsServers, &error)) {
            next->second.dnsApplied = true;
        }
    }

    impl_->persist();
}

std::string NetworkRegistry::primarySession() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->primaryId;
}

bool NetworkRegistry::applyRoute(const std::string& sessionId,
                                 const RouteResource& route,
                                 RegistryResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RegistryResult local;

    const auto session = impl_->sessions.find(sessionId);
    if (session == impl_->sessions.end()) {
        local.error = "соединение не зарегистрировано в реестре: " + sessionId;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Проверка конфликта выполняется до изменения состояния системы:
    // занятый префикс остаётся нетронутым.
    std::string conflictId;
    std::string conflictName;
    if (impl_->findConflict(sessionId, route, &conflictId, &conflictName)) {
        local.error = "Маршрут " + route.prefix + " уже занят соединением «" + conflictName + "»";
        local.conflictOwnerId = conflictId;
        local.conflictOwnerName = conflictName;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Снимок снимается до первого изменения сетевого состояния.
    std::string error;
    if (!impl_->ensureSnapshot(&error)) {
        local.error = error;
        if (result) {
            *result = local;
        }
        return false;
    }

    if (!impl_->backend || !impl_->backend->applyRoute(route, &error)) {
        local.error = error.empty() ? "не удалось применить маршрут " + route.prefix : error;
        if (result) {
            *result = local;
        }
        return false;
    }

    session->second.routes.push_back(route);
    impl_->persist();

    local.ok = true;
    local.applied = true;
    if (result) {
        *result = local;
    }
    return true;
}

bool NetworkRegistry::applyDns(const std::string& sessionId,
                               const std::vector<std::string>& servers,
                               RegistryResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RegistryResult local;

    const auto session = impl_->sessions.find(sessionId);
    if (session == impl_->sessions.end()) {
        local.error = "соединение не зарегистрировано в реестре: " + sessionId;
        if (result) {
            *result = local;
        }
        return false;
    }

    if (servers.empty()) {
        local.error = "список DNS-серверов пуст";
        if (result) {
            *result = local;
        }
        return false;
    }

    std::string error;
    if (!impl_->ensureSnapshot(&error)) {
        local.error = error;
        if (result) {
            *result = local;
        }
        return false;
    }

    session->second.dnsServers = servers;

    // Системный DNS применяет только основное соединение: слот DNS на
    // macOS общий, и второй клиент перезаписал бы настройки первого.
    if (impl_->primaryId != sessionId) {
        session->second.dnsApplied = false;
        impl_->persist();
        local.ok = true;
        local.applied = false;
        if (result) {
            *result = local;
        }
        return true;
    }

    if (!impl_->backend || !impl_->backend->applyDns(servers, &error)) {
        local.error = error.empty() ? "не удалось применить DNS" : error;
        if (result) {
            *result = local;
        }
        return false;
    }

    session->second.dnsApplied = true;
    impl_->persist();

    local.ok = true;
    local.applied = true;
    if (result) {
        *result = local;
    }
    return true;
}

bool NetworkRegistry::releaseSession(const std::string& sessionId, RegistryResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    RegistryResult local;

    const auto session = impl_->sessions.find(sessionId);
    if (session == impl_->sessions.end()) {
        local.ok = true;
        if (result) {
            *result = local;
        }
        return true;
    }

    std::string error;

    // Снимаются только маршруты этого соединения: чужие ресурсы
    // остаются в силе.
    for (const auto& route : session->second.routes) {
        if (!impl_->backend || !impl_->backend->removeRoute(route, &error)) {
            local.error = error.empty() ? "не удалось снять маршрут " + route.prefix : error;
            if (result) {
                *result = local;
            }
            return false;
        }
    }

    // Если соединение владело системным DNS, настройки возвращаются
    // к снимку, сделанному до установки туннелей.
    if (session->second.dnsApplied) {
        if (!impl_->backend || !impl_->backend->restoreDns(impl_->snapshot.dnsServers, &error)) {
            local.error = error.empty() ? "не удалось восстановить DNS" : error;
            if (result) {
                *result = local;
            }
            return false;
        }
        session->second.dnsApplied = false;
    }

    impl_->sessions.erase(session);
    if (impl_->primaryId == sessionId) {
        impl_->primaryId.clear();
    }
    impl_->persist();

    local.ok = true;
    if (result) {
        *result = local;
    }
    return true;
}

std::vector<OwnedResource> NetworkRegistry::resources() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->collectResources();
}

bool NetworkRegistry::hasSnapshot() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->snapshotTaken;
}

NetworkSnapshot NetworkRegistry::snapshot() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->snapshot;
}

std::string NetworkRegistry::describe() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    std::ostringstream stream;
    stream << "владелец DNS: " << (impl_->primaryId.empty() ? "нет" : impl_->primaryId);
    for (const auto& [id, entry] : impl_->sessions) {
        stream << "; " << id << " (" << entry.name << "): маршрутов " << entry.routes.size();
        if (!entry.dnsServers.empty()) {
            stream << ", DNS " << (entry.dnsApplied ? "системно" : "не системно");
        }
    }
    return stream.str();
}

} // namespace zae::core
