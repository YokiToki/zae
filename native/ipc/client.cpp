#include "zae/ipc/client.hpp"

#include <chrono>
#include <thread>

namespace zae::ipc {
namespace {

/// Разделяет список значений, переданных через запятую.
std::vector<std::string> splitList(const std::vector<std::uint8_t>& value) {
    std::vector<std::string> result;
    std::string current;
    for (const auto byte : value) {
        if (byte == ',') {
            if (!current.empty()) {
                result.push_back(current);
            }
            current.clear();
            continue;
        }
        current += static_cast<char>(byte);
    }
    if (!current.empty()) {
        result.push_back(current);
    }
    return result;
}

/// Разбирает список сессий из тела ответа.
///
/// Поля сессий идут подряд: идентификатор начинает новую сессию,
/// остальные поля заполняют текущую.
std::vector<SessionInfo> parseSessions(const Frame& frame) {
    std::vector<SessionInfo> sessions;
    SessionInfo current;
    bool hasCurrent = false;

    for (const auto& field : frame.fields) {
        switch (field.id) {
        case FieldId::SessionId: {
            if (hasCurrent) {
                sessions.push_back(current);
            }
            current = SessionInfo {};
            current.id = std::string(field.value.begin(), field.value.end());
            hasCurrent = true;
            break;
        }
        case FieldId::SessionProfileId:
            if (hasCurrent) {
                current.profileId = std::string(field.value.begin(), field.value.end());
            }
            break;
        case FieldId::SessionState:
            if (hasCurrent && field.value.size() == 4) {
                const auto value = (static_cast<std::uint32_t>(field.value[0]) << 24) |
                                   (static_cast<std::uint32_t>(field.value[1]) << 16) |
                                   (static_cast<std::uint32_t>(field.value[2]) << 8) |
                                   static_cast<std::uint32_t>(field.value[3]);
                current.state = static_cast<SessionStateKind>(value);
            }
            break;
        case FieldId::BytesIn:
            if (hasCurrent && field.value.size() == 8) {
                std::uint64_t value = 0;
                for (const auto byte : field.value) {
                    value = (value << 8) | byte;
                }
                current.bytesIn = value;
            }
            break;
        case FieldId::BytesOut:
            if (hasCurrent && field.value.size() == 8) {
                std::uint64_t value = 0;
                for (const auto byte : field.value) {
                    value = (value << 8) | byte;
                }
                current.bytesOut = value;
            }
            break;
        case FieldId::TunnelInterface:
            if (hasCurrent) {
                current.tunnel.interfaceName =
                    std::string(field.value.begin(), field.value.end());
            }
            break;
        case FieldId::TunnelDnsState:
            if (hasCurrent) {
                current.tunnel.dnsState =
                    std::string(field.value.begin(), field.value.end());
            }
            break;
        case FieldId::TunnelDnsServers:
            if (hasCurrent) {
                current.tunnel.dnsServers = splitList(field.value);
            }
            break;
        case FieldId::TunnelAddresses:
            if (hasCurrent) {
                current.tunnel.addresses = splitList(field.value);
            }
            break;
        case FieldId::TunnelRoutes:
            if (hasCurrent) {
                current.tunnel.routes = splitList(field.value);
            }
            break;
        case FieldId::TunnelMtu:
            if (hasCurrent && field.value.size() == 4) {
                const auto value = (static_cast<std::uint32_t>(field.value[0]) << 24) |
                                   (static_cast<std::uint32_t>(field.value[1]) << 16) |
                                   (static_cast<std::uint32_t>(field.value[2]) << 8) |
                                   static_cast<std::uint32_t>(field.value[3]);
                current.tunnel.mtu = value;
            }
            break;
        default:
            break;
        }
    }

    if (hasCurrent) {
        sessions.push_back(current);
    }
    return sessions;
}

} // namespace

IpcClient::IpcClient(IpcClientConfig config) : config_(std::move(config)) {}

IpcClient::~IpcClient() {
    disconnect();
}

bool IpcClient::connected() const {
    return connected_;
}

bool IpcClient::versionMismatch() const {
    return versionMismatch_;
}

std::uint16_t IpcClient::serverVersion() const {
    return serverVersion_;
}

const std::string& IpcClient::serverName() const {
    return serverName_;
}

void IpcClient::disconnect() {
    connected_ = false;
    if (transport_) {
        transport_->close();
        transport_.reset();
    }
}

bool IpcClient::connect(IpcError& error) {
    disconnect();
    versionMismatch_ = false;
    serverVersion_ = 0;
    serverName_.clear();

    int fd = -1;
    std::string reason;
    if (!connectUnixSocket(config_.socketPath, fd, reason)) {
        error.code = ErrorCode::SocketUnavailable;
        error.message = "Сокет помощника недоступен: " + reason;
        return false;
    }

    transport_ = std::make_unique<FrameTransport>(fd);
    return performHandshake(error);
}

bool IpcClient::performHandshake(IpcError& error) {
    if (!sendHello(error)) {
        disconnect();
        return false;
    }

    Frame frame;
    if (!readResponse(frame, error)) {
        disconnect();
        return false;
    }

    if (frame.type == FrameType::Error) {
        error.code = static_cast<ErrorCode>(getUint32(frame, FieldId::ErrorCode,
                                                       static_cast<std::uint32_t>(ErrorCode::Internal)));
        error.message = getString(frame, FieldId::Message);
        if (error.message.empty()) {
            error.message = "Помощник отклонил рукопожатие";
        }
        versionMismatch_ = error.isVersionMismatch();
        disconnect();
        return false;
    }

    if (frame.type != FrameType::HelloAck) {
        error.code = ErrorCode::InvalidFrame;
        error.message = "Ожидалось подтверждение рукопожатия, получено: " +
                        std::string(toString(frame.type));
        disconnect();
        return false;
    }

    serverVersion_ = static_cast<std::uint16_t>(getUint32(frame, FieldId::ProtocolVersion,
                                                           kProtocolVersion));
    serverName_ = getString(frame, FieldId::ServerName);
    connected_ = true;
    return true;
}

bool IpcClient::sendHello(IpcError& error) {
    Frame hello;
    hello.type = FrameType::Hello;
    hello.version = config_.protocolVersion;
    hello.sequence = ++sequence_;
    setString(hello, FieldId::ClientName, config_.clientName);
    setUint32(hello, FieldId::ProtocolVersion, config_.protocolVersion);

    std::string reason;
    if (!transport_->writeFrame(hello, reason)) {
        error.code = ErrorCode::SocketUnavailable;
        error.message = "Не удалось отправить рукопожатие: " + reason;
        return false;
    }
    return true;
}

bool IpcClient::readResponse(Frame& frame, IpcError& error) {
    ErrorCode code = ErrorCode::None;
    std::string reason;

    const auto status = transport_->readFrame(frame, config_.requestTimeoutMs, code, reason);
    switch (status) {
    case ReadStatus::Ok:
        return true;
    case ReadStatus::Timeout:
        error.code = ErrorCode::SocketUnavailable;
        error.message = "Помощник не ответил вовремя";
        return false;
    case ReadStatus::TooLarge:
        error.code = ErrorCode::MessageTooLarge;
        error.message = reason;
        return false;
    case ReadStatus::Closed:
        error.code = ErrorCode::SocketUnavailable;
        error.message = "Помощник закрыл соединение";
        return false;
    case ReadStatus::Invalid:
    default:
        error.code = code == ErrorCode::None ? ErrorCode::InvalidFrame : code;
        error.message = reason;
        return false;
    }
}

bool IpcClient::request(CommandId command, const std::vector<Field>& fields, Frame& response,
                         IpcError& error) {
    if (!connected_ || !transport_) {
        error.code = ErrorCode::SocketUnavailable;
        error.message = "Соединение с помощником не установлено";
        return false;
    }

    Frame request;
    request.type = FrameType::Request;
    request.version = kProtocolVersion;
    request.sequence = ++sequence_;
    setUint32(request, FieldId::CommandId, static_cast<std::uint32_t>(command));
    for (const auto& field : fields) {
        request.fields.push_back(field);
    }

    std::string reason;
    if (!transport_->writeFrame(request, reason)) {
        error.code = ErrorCode::SocketUnavailable;
        error.message = "Не удалось отправить запрос: " + reason;
        connected_ = false;
        return false;
    }

    if (!readResponse(response, error)) {
        connected_ = false;
        return false;
    }

    if (response.type == FrameType::Error) {
        error.code = static_cast<ErrorCode>(
            getUint32(response, FieldId::ErrorCode, static_cast<std::uint32_t>(ErrorCode::Internal)));
        error.message = getString(response, FieldId::Message);
        if (error.message.empty()) {
            error.message = "Помощник вернул ошибку";
        }
        return false;
    }

    const auto status = getUint32(response, FieldId::Status, 0);
    if (status != 0) {
        error.code = static_cast<ErrorCode>(status);
        error.message = getString(response, FieldId::Message);
        if (error.message.empty()) {
            error.message = "Помощник отклонил запрос: " + std::string(toString(error.code));
        }
        return false;
    }

    return true;
}

bool IpcClient::listSessions(std::vector<SessionInfo>& sessions, IpcError& error) {
    Frame response;
    if (!request(CommandId::ListSessions, {}, response, error)) {
        return false;
    }
    sessions = parseSessions(response);
    return true;
}

bool IpcClient::sessionState(const std::string& sessionId, SessionInfo& session, IpcError& error) {
    std::vector<Field> fields;
    Field field;
    field.id = FieldId::SessionId;
    field.value.assign(sessionId.begin(), sessionId.end());
    fields.push_back(std::move(field));

    Frame response;
    if (!request(CommandId::SessionState, fields, response, error)) {
        return false;
    }

    const auto sessions = parseSessions(response);
    if (sessions.empty()) {
        error.code = ErrorCode::UnknownSession;
        error.message = "Сессия не найдена: " + sessionId;
        return false;
    }
    session = sessions.front();
    return true;
}

bool IpcClient::connectSession(const ConnectRequest& connectRequest, std::string& sessionId,
                               IpcError& error) {
    std::vector<Field> fields;

    auto addString = [&fields](FieldId id, const std::string& value) {
        Field field;
        field.id = id;
        field.value.assign(value.begin(), value.end());
        fields.push_back(std::move(field));
    };

    addString(FieldId::ProfileId, connectRequest.profileId);
    addString(FieldId::Config, connectRequest.config);
    addString(FieldId::Username, connectRequest.username);
    addString(FieldId::Password, connectRequest.password);
    addString(FieldId::ChallengeResponse, connectRequest.challengeResponse);

    Frame response;
    if (!request(CommandId::Connect, fields, response, error)) {
        return false;
    }

    sessionId = getString(response, FieldId::SessionId);
    if (sessionId.empty()) {
        error.code = ErrorCode::Internal;
        error.message = "Помощник не вернул идентификатор сессии";
        return false;
    }
    return true;
}

bool IpcClient::disconnectSession(const std::string& sessionId, IpcError& error) {
    std::vector<Field> fields;
    Field field;
    field.id = FieldId::SessionId;
    field.value.assign(sessionId.begin(), sessionId.end());
    fields.push_back(std::move(field));

    Frame response;
    return request(CommandId::Disconnect, fields, response, error);
}

bool IpcClient::ping(IpcError& error) {
    Frame response;
    return request(CommandId::Ping, {}, response, error);
}

bool IpcClient::reconnect(IpcError& error) {
    const int attempts = config_.reconnectAttempts > 0 ? config_.reconnectAttempts : 1;

    IpcError lastError;
    for (int attempt = 0; attempt < attempts; ++attempt) {
        if (connect(lastError)) {
            error = lastError;
            return true;
        }
        if (attempt + 1 < attempts) {
            std::this_thread::sleep_for(std::chrono::milliseconds(config_.reconnectDelayMs));
        }
    }

    error = lastError;
    return false;
}

} // namespace zae::ipc
