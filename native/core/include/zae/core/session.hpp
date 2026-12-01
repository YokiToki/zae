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

#include "zae/core/tun_provider.hpp"

namespace zae::core {

/// Состояние сессии. Дублирует состояния, видимые в Kotlin (TunnelState).
enum class SessionState {
    Disconnected,
    Connecting,
    Connected,
    Disconnecting,
    Error,
};

/// Запрос учётных данных или ответа на challenge.
struct AuthChallenge {
    std::string challenge;
    bool isDynamic;
};

/// Счётчики трафика сессии.
struct TrafficStats {
    std::uint64_t bytesIn = 0;
    std::uint64_t bytesOut = 0;
};

/// Событие сессии, транслируемое в Kotlin.
struct SessionEvent {
    enum class Kind { StateChanged, AuthRequired, Log, Stats, Error };

    Kind kind = Kind::StateChanged;
    SessionState state = SessionState::Disconnected;
    AuthChallenge challenge;
    TrafficStats stats;
    std::string message;
};

/// Подписка на события сессии.
using EventSink = std::function<void(const SessionEvent&)>;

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
    void stop();

    SessionState state() const noexcept;
    TrafficStats stats() const noexcept;

    /// Передаёт ответ на запрос аутентификации.
    void provideCredentials(const std::string& username, const std::string& password);
    void provideChallengeResponse(const std::string& response);
    void cancelAuth();

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace zae::core
