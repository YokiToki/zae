// Общий нативный слой ZAE: жизненный цикл VPN-сессии.
//
// Слой используется и JNI-обвязкой Android, и привилегированным
// помощником macOS, поэтому не зависит от платформенных API.

#pragma once

#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <vector>

#include "zae/core/events.hpp"
#include "zae/core/tun_provider.hpp"

namespace zae::core {

/// Защита транспортного сокета от маршрутизации через сам VPN.
///
/// Вызывается ядром из потока соединения для каждого сокета, через который
/// идёт трафик к серверу. На Android реализация вызывает
/// `VpnService.protect(fd)`, на macOS достаточно вернуть true.
using SocketProtectCallback = std::function<bool(int socket, const std::string& remote, bool ipv6)>;

/// Параметры запуска сессии.
struct SessionOptions {
    /// Источник тун-интерфейса. На macOS не нужен: ядро поднимает utun само.
    std::shared_ptr<TunProvider> tun;

    /// Защита транспортных сокетов. По умолчанию сокеты не защищаются.
    SocketProtectCallback protect;

    /// Требовать защиту транспортных сокетов.
    ///
    /// На Android это обязательное условие: без `protect()` транспорт к
    /// серверу завернётся в сам туннель и соединение не установится.
    /// На macOS защита не нужна — ядро само добавляет маршрут в обход
    /// туннеля для адреса сервера.
    bool requireSocketProtect = false;

    /// Применять ли DNS-сервер туннеля системно.
    ///
    /// На macOS ядро записывает DNS в конфигурацию primary-сетевого сервиса
    /// (`Setup:/Network/Service/<uuid>/DNS`). Это единственный глобальный
    /// слот, поэтому применять его может только одно соединение: второе
    /// перезаписало бы DNS первого. По политике D5 системный DNS
    /// применяет основное соединение, а дополнительные используют
    /// split-DNS (доменные запросы) и не трогают системные настройки.
    ///
    /// Если значение равно false, push-опция `dhcp-option DNS` отбрасывается
    /// ядром, и системные DNS-серверы не меняются.
    bool applySystemDns = true;

    /// Число допустимых неудачных попыток аутентификации.
    ///
    /// Ноль означает бесконечные попытки: пользователь может вводить пароль
    /// столько раз, сколько считает нужным. Положительное значение
    /// ограничивает число попыток: после исчерпания сессия завершается
    /// ошибкой, чтобы не долбить сервер и не оставлять сессию висеть.
    int maxAuthAttempts = 0;
};

/// Сведения о поднятом туннеле: что ядро разобрало и что применено.
///
/// Разделение отражает архитектуру ZAE: ядро OpenVPN отвечает за получение,
/// разбор и интерпретацию push-опций, а платформенный адаптер — за применение
/// полученных сетевых настроек к операционной системе. Поэтому в сведениях
/// есть и разобранная конфигурация, и результат применения.
struct TunnelInfo {
    /// Имя интерфейса туннеля (например, utun4 на macOS).
    std::string interfaceName;

    /// Состояние системного DNS: applied, conflict, split или none.
    std::string dnsState;

    /// Адреса DNS, объявленные сервером для туннеля.
    std::vector<std::string> dnsServers;

    /// Адреса тун-интерфейса в виде «адрес/префикс».
    std::vector<std::string> addresses;

    /// Маршруты туннеля в виде «сеть/префикс».
    std::vector<std::string> routes;

    /// Исключённые из туннеля маршруты (локальная сеть).
    std::vector<std::string> excludedRoutes;

    /// Домены поиска, объявленные сервером.
    std::vector<std::string> searchDomains;

    /// Адрес сервера OpenVPN.
    std::string remoteAddress;

    /// MTU тун-интерфейса; 0 — ядро не определило.
    int mtu = 0;

    /// Сервер перенаправляет весь трафик в туннель.
    bool rerouteGateway = false;
};

/// Управление жизненным циклом одной VPN-сессии.
class Session {
  public:
    Session(std::string id, std::string profileId);
    ~Session();

    Session(const Session&) = delete;
    Session& operator=(const Session&) = delete;

    /// Запускает подключение по конфигурации.
    ///
    /// Возвращает текст ошибки, если конфигурацию не удалось разобрать.
    /// В противном случае подключение выполняется в отдельном потоке,
    /// а прогресс передаётся в sink.
    std::string start(const std::string& config, EventSink sink, SessionOptions options = {});

    /// Останавливает сессию.
    ///
    /// Безопасно вызывается из любого потока, в том числе из потока самой
    /// сессии и из подписки на события. Повторные вызовы ничего не делают.
    void stop();

    SessionState state() const noexcept;
    TrafficStats stats() const noexcept;

    /// Забирает накопленные записи журнала сессии и очищает буфер.
    ///
    /// Журнал хранится в ограниченном буфере: если потребитель не
    /// забирает записи вовремя, самые старые вытесняются, а счётчик
    /// потерь увеличивается. По счётчику видно, что часть журнала не
    /// попала к потребителю.
    std::vector<std::string> journalEntries();

    /// Число записей журнала, потерянных из-за переполнения буфера.
    std::uint64_t droppedJournalEntries() const noexcept;

    /// Число неудачных попыток аутентификации за время сессии.
    int authAttempts() const noexcept;

    /// Сведения о поднятом туннеле.
    ///
    /// Значения заполняются после успешного создания тун-интерфейса: имя
    /// интерфейса и состояние DNS приходят от платформенного адаптера,
    /// адреса, маршруты и MTU — из разбора push-опций ядром.
    ///
    /// Сведения нужны, чтобы отличать туннель ZAE от других туннелей на той
    /// же машине: проверки и диагностика опираются на имя интерфейса и
    /// адреса, а не на «любой utun».
    TunnelInfo tunnelInfo() const noexcept;

    /// Передаёт ответ на запрос аутентификации.
    void provideCredentials(const std::string& username, const std::string& password);
    void provideChallengeResponse(const std::string& response);
    void cancelAuth();

  private:
    struct Impl;
    std::shared_ptr<Impl> impl_;
};

} // namespace zae::core
