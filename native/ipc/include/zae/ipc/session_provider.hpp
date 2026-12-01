// Абстракция доступа к VPN-сессиям для IPC-обработчика.
//
// IPC-слой не знает о zae::core::SessionManager: обработчик работает с
// этим интерфейсом, а конкретная реализация (в помощнике) переводит
// вызовы в вызовы менеджера сессий. Так IPC-слой остаётся
// переиспользуемым, а менеджер сессий можно менять независимо.

#pragma once

#include <sys/types.h>

#include <cstdint>
#include <string>
#include <vector>

#include "zae/ipc/protocol.hpp"

namespace zae::ipc {

/// Сведения о поднятом туннеле в терминах IPC.
struct TunnelState {
    /// Имя интерфейса туннеля.
    std::string interfaceName;

    /// Состояние системного DNS: applied, conflict, split или none.
    std::string dnsState;

    /// Адреса DNS туннеля.
    std::vector<std::string> dnsServers;

    /// Адреса тун-интерфейса.
    std::vector<std::string> addresses;

    /// Маршруты туннеля.
    std::vector<std::string> routes;

    /// MTU тун-интерфейса.
    std::uint32_t mtu = 0;
};

/// Сведения об активной сессии.
struct SessionInfo {
    /// Идентификатор сессии.
    std::string id;

    /// Идентификатор профиля, по которому создана сессия.
    std::string profileId;

    /// Состояние сессии.
    SessionStateKind state = SessionStateKind::Disconnected;

    /// Принято байт.
    std::uint64_t bytesIn = 0;

    /// Отправлено байт.
    std::uint64_t bytesOut = 0;

    /// Сведения о поднятом туннеле.
    ///
    /// Пустые значения означают, что туннель ещё не поднят. По имени
    /// интерфейса и адресам туннеля клиент отличает туннель ZAE от других
    /// туннелей, поднятых на той же машине.
    TunnelState tunnel;
};

/// Параметры подключения, переданные клиентом.
struct ConnectRequest {
    /// Идентификатор профиля.
    std::string profileId;

    /// Конфигурация .ovpn (уже проверенная политикой безопасности).
    std::string config;

    /// Имя пользователя.
    std::string username;

    /// Пароль (секрет: не попадает в журналы).
    std::string password;

    /// Ответ на challenge (секрет: не попадает в журналы).
    std::string challengeResponse;

    /// Идентификатор пользователя, от имени которого пришёл запрос.
    uid_t peerUid = 0;
};

/// Источник состояния VPN-сессий.
class SessionProvider {
  public:
    virtual ~SessionProvider() = default;

    /// Возвращает список активных сессий.
    virtual std::vector<SessionInfo> listSessions() = 0;

    /// Запускает подключение.
    ///
    /// Возвращает false, если подключение отклонено; тогда reason
    /// содержит понятное описание причины.
    virtual bool startSession(const ConnectRequest& request, std::string& sessionId,
                              std::string& reason) = 0;

    /// Останавливает сессию.
    ///
    /// Возвращает false, если сессии с таким идентификатором нет.
    virtual bool stopSession(const std::string& sessionId, std::string& reason) = 0;
};

} // namespace zae::ipc
