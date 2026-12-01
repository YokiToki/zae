// Состояние сетевого стека macOS.
//
// Помощник работает с правами root, поэтому может читать и изменять
// маршруты. Модуль используется для двух задач:
//   * обнаружение конфликта маршрутов до подключения второго туннеля;
//   * проверка восстановления сетевого состояния после отключения.

#pragma once

#include <string>
#include <vector>

namespace zae::helper {

/// Маршрут по умолчанию.
struct DefaultRoute {
    /// Признак того, что маршрут найден.
    bool valid = false;
    /// Интерфейс, через который идёт трафик по умолчанию (например, `en0`).
    std::string interface;
    /// Шлюз по умолчанию.
    std::string gateway;
};

/// Возвращает текущий маршрут по умолчанию.
DefaultRoute queryDefaultRoute();

/// Возвращает имена активных интерфейсов utun.
std::vector<std::string> activeUtunInterfaces();

/// Признак того, что сейчас активен full-tunnel VPN.
///
/// Определяется по маршруту по умолчанию: если трафик по умолчанию идёт
/// через интерфейс utun, значит маршруты уже перенаправлены в туннель.
bool isFullTunnelActive();

/// Возвращает список активных маршрутов IPv4 (сеть и интерфейс).
std::vector<std::pair<std::string, std::string>> ipv4Routes();

/// Состояние DNS в динамическом хранилище SystemConfiguration.
///
/// Ядро OpenVPN 3 на macOS записывает DNS туннеля в конфигурацию
/// primary-сетевого сервиса (Setup:/Network/Service/<uuid>/DNS) — это
/// единственный глобальный слот DNS. Дополнительно ядро использует
/// split-DNS слот State:/Network/Service/OpenVPNConnect/DNS.
struct DnsState {
    /// Идентификатор primary-сетевого сервиса (UUID).
    std::string primaryService;
    /// DNS-серверы, записанные в глобальный слот (через запятую).
    std::string setupServers;
    /// Домены поиска, записанные в глобальный слот (через запятую).
    std::string setupSearchDomains;
    /// DNS-серверы split-DNS слота (через запятую).
    std::string splitServers;
    /// Домены, разрешаемые через split-DNS (через запятую).
    std::string splitDomains;
    /// DNS-серверы эффективной конфигурации primary-сервиса (через запятую).
    std::string stateServers;
    /// Признак того, что состояние удалось прочитать.
    bool valid = false;
};

/// Возвращает текущее состояние DNS в динамическом хранилище.
DnsState queryDnsState();

/// Записывает DNS-сервер в указанную зону динамического хранилища.
///
/// Зона `setup` — `Setup:/Network/Service/<uuid>/DNS` (конфигурация
/// primary-сервиса, куда пишет ядро OpenVPN 3). Зона `state` —
/// `State:/Network/Service/<uuid>/DNS` (эффективная конфигурация, которую
/// читает `scutil --dns`).
///
/// Команда нужна для проверки механизма применения DNS на macOS: ядро
/// пишет в Setup-зону, но система может вернуть прежнее значение.
bool applyDnsServers(const std::string& zone, const std::string& address);

/// Проверяет, что система разрешает доменное имя.
///
/// Возвращает true, если системный резолвер отвечает. Ожидание
/// ограничено: если резолвер недоступен, проверка не должна висеть дольше
/// указанного числа секунд.
bool resolvesHostname(const std::string& hostname, int timeoutSeconds);

} // namespace zae::helper
