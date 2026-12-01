// Клиент защищённого IPC-протокола версии 1.
//
// Клиент умеет:
//   * устанавливать соединение с помощником и выполнять рукопожатие;
//   * сообщать о несовместимости версий понятным сообщением;
//   * корректно обрабатывать недоступность сокета (помощник не запущен);
//   * переподключаться после разрыва соединения.

#pragma once

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "zae/ipc/frame.hpp"
#include "zae/ipc/protocol.hpp"
#include "zae/ipc/session_provider.hpp"
#include "zae/ipc/transport.hpp"

namespace zae::ipc {

/// Ошибка обмена с помощником.
struct IpcError {
    /// Код ошибки протокола.
    ErrorCode code = ErrorCode::None;

    /// Описание ошибки.
    std::string message;

    /// Сообщает об отсутствии ошибки.
    bool ok() const { return code == ErrorCode::None; }

    /// Признак несовместимости версий протокола.
    bool isVersionMismatch() const { return code == ErrorCode::VersionMismatch; }
};

/// Настройки клиента.
struct IpcClientConfig {
    /// Путь unix-сокета помощника.
    std::string socketPath = kDefaultSocketPath;

    /// Таймаут рукопожатия, миллисекунды.
    int handshakeTimeoutMs = kDefaultHandshakeTimeoutMs;

    /// Таймаут ожидания ответа на команду, миллисекунды.
    int requestTimeoutMs = kDefaultRequestTimeoutMs;

    /// Сколько попыток переподключения выполняет reconnect().
    int reconnectAttempts = 3;

    /// Пауза между попытками переподключения, миллисекунды.
    int reconnectDelayMs = 500;

    /// Имя клиента, передаваемое в рукопожатии.
    std::string clientName = "zae-app";

    /// Объявляемая версия протокола.
    ///
    /// Служит для проверки несовместимости версий: клиент с другой
    /// версией должен получить отказ с понятным сообщением.
    std::uint16_t protocolVersion = kProtocolVersion;
};

/// Клиент протокола версии 1.
class IpcClient {
  public:
    explicit IpcClient(IpcClientConfig config = {});

    ~IpcClient();

    IpcClient(const IpcClient&) = delete;
    IpcClient& operator=(const IpcClient&) = delete;

    /// Подключается к помощнику и выполняет рукопожатие.
    bool connect(IpcError& error);

    /// Закрывает соединение.
    void disconnect();

    /// Сообщает, установлено ли соединение.
    bool connected() const;

    /// Сообщает, было ли последнее рукопожатие отклонено по версии.
    bool versionMismatch() const;

    /// Возвращает версию протокола помощника (0, если рукопожатие не было).
    std::uint16_t serverVersion() const;

    /// Возвращает имя помощника.
    const std::string& serverName() const;

    /// Отправляет команду и ждёт ответа.
    bool request(CommandId command, const std::vector<Field>& fields, Frame& response,
                 IpcError& error);

    /// Возвращает список активных сессий.
    bool listSessions(std::vector<SessionInfo>& sessions, IpcError& error);

    /// Запрашивает состояние одной сессии.
    bool sessionState(const std::string& sessionId, SessionInfo& session, IpcError& error);

    /// Отправляет запрос на подключение.
    bool connectSession(const ConnectRequest& connectRequest, std::string& sessionId,
                        IpcError& error);

    /// Отправляет запрос на отключение.
    bool disconnectSession(const std::string& sessionId, IpcError& error);

    /// Проверяет живость соединения.
    bool ping(IpcError& error);

    /// Переподключается к помощнику.
    ///
    /// Выполняется до reconnectAttempts попыток с паузой reconnectDelayMs.
    /// Прежнее соединение закрывается.
    bool reconnect(IpcError& error);

  private:
    bool performHandshake(IpcError& error);
    bool sendHello(IpcError& error);
    bool readResponse(Frame& frame, IpcError& error);

    IpcClientConfig config_;
    std::unique_ptr<FrameTransport> transport_;
    std::uint32_t sequence_ = 0;
    bool connected_ = false;
    bool versionMismatch_ = false;
    std::uint16_t serverVersion_ = 0;
    std::string serverName_;
};

} // namespace zae::ipc
