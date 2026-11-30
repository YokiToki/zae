// Менеджер сессий ZAE.
//
// Управляет несколькими одновременными VPN-соединениями: на macOS это
// несколько параллельных туннелей, на Android — один (ограничение системы).

#pragma once

#include <functional>
#include <map>
#include <memory>
#include <string>
#include <vector>

#include "zae/core/session.hpp"

namespace zae::core {

/// Реестр активных сессий.
class SessionManager {
public:
    using SessionListSink = std::function<void(const std::vector<SessionState>&)>;

    SessionManager();
    ~SessionManager();

    /// Создаёт сессию и запускает подключение.
    std::string createSession(const std::string& profileId,
                              const std::string& config,
                              EventSink sink);

    /// Останавливает сессию по идентификатору.
    void stopSession(const std::string& sessionId);

    /// Останавливает все сессии.
    void stopAll();

    /// Возвращает состояния всех сессий (для восстановления состояния UI).
    std::vector<SessionState> sessionStates() const;

private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace zae::core
