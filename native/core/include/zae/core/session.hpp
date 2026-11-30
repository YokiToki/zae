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

/// Управление жизненным циклом одной VPN-сессии.
class Session {
public:
    Session(std::string id, std::string profileId);
    ~Session();

    Session(const Session&) = delete;
    Session& operator=(const Session&) = delete;

    /// Запускает подключение по конфигурации.
    void start(const std::string& config, EventSink sink);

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
