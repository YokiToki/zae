// События и счётчики VPN-сессии.
//
// Вынесены в отдельный заголовок, чтобы от них зависели и слой сессии, и
// единый поток событий: описание события не должно тянуть за собой ядро.

#pragma once

#include <cstdint>
#include <functional>
#include <string>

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
    bool isDynamic = false;
};

/// Счётчики трафика сессии.
///
/// Значения читаются из ядра (счётчики тун-интерфейса) и дополняются
/// длительностью соединения, которую считает слой сессии: ядро времени
/// соединения не сообщает.
struct TrafficStats {
    std::uint64_t bytesIn = 0;
    std::uint64_t bytesOut = 0;
    std::uint64_t packetsIn = 0;
    std::uint64_t packetsOut = 0;
    std::uint64_t errorsIn = 0;
    std::uint64_t errorsOut = 0;

    /// Длительность текущего соединения в секундах. Пока сессия не
    /// подключена, значение равно нулю.
    std::uint64_t connectedSeconds = 0;
};

/// Счётчики транспорта сессии.
///
/// Это счётчики канала до сервера, а не тун-интерфейса: в них входит и
/// управляющий канал. По ним видно, что сервер перестал отвечать, даже
/// когда трафик туннеля идёт только в одну сторону.
struct TransportStats {
    std::uint64_t bytesIn = 0;
    std::uint64_t bytesOut = 0;
    std::uint64_t packetsIn = 0;
    std::uint64_t packetsOut = 0;

    /// Прошло времени с последнего пакета, полученного от сервера.
    ///
    /// Значение равно нулю, пока сервер не прислал ни одного пакета, и
    /// отрицательному числу, если ядро не может его определить.
    std::int64_t idleMillis = -1;
};

/// Событие сессии, транслируемое в Kotlin.
struct SessionEvent {
    enum class Kind { StateChanged, AuthRequired, Log, Stats, Error };

    Kind kind = Kind::StateChanged;
    SessionState state = SessionState::Disconnected;
    AuthChallenge challenge;
    TrafficStats stats;
    std::string message;

    /// Порядковый номер события.
    ///
    /// Номера выдаёт единый поток событий, поэтому по ним видно, что
    /// события доставлены в порядке постановки в очередь, даже если
    /// источники событий работают в разных потоках.
    std::uint64_t sequence = 0;
};

/// Подписка на события сессии.
using EventSink = std::function<void(const SessionEvent&)>;

} // namespace zae::core
