// Менеджер сессий ZAE.
//
// Управляет несколькими одновременными VPN-соединениями: на macOS это
// несколько параллельных туннелей, на Android — один (ограничение системы).

#pragma once

#include <functional>
#include <map>
#include <memory>
#include <mutex>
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
    ///
    /// Возвращает идентификатор сессии. Если конфигурацию не удалось
    /// разобрать, идентификатор всё равно выдаётся, а событие с ошибкой
    /// приходит в sink.
    ///
    /// Перед запуском проверяется совместимость маршрутов с уже активными
    /// сессиями: активный маршрут по умолчанию исключает любой другой
    /// маршрут по умолчанию, а пересекающиеся подсети отклоняются.
    /// В этом случае сессия не запускается, а в sink приходит событие с
    /// ошибкой.
    std::string createSession(const std::string& profileId, const std::string& config,
                              EventSink sink, SessionOptions options = {});

    /// Останавливает сессию по идентификатору.
    void stopSession(const std::string& sessionId);

    /// Останавливает все сессии.
    void stopAll();

    /// Возвращает состояния всех сессий (для восстановления состояния UI).
    std::vector<SessionState> sessionStates() const;

    /// Возвращает сессию по идентификатору либо nullptr.
    std::shared_ptr<Session> session(const std::string& sessionId) const;

    /// Возвращает все активные сессии вместе с их идентификаторами.
    std::vector<std::pair<std::string, std::shared_ptr<Session>>> sessions() const;

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace zae::core
