#include "zae/ipc/frame.hpp"

#include <cstring>

namespace zae::ipc {
namespace {

void appendUint16(std::vector<std::uint8_t>& out, std::uint16_t value) {
    out.push_back(static_cast<std::uint8_t>((value >> 8) & 0xFFu));
    out.push_back(static_cast<std::uint8_t>(value & 0xFFu));
}

void appendUint32(std::vector<std::uint8_t>& out, std::uint32_t value) {
    out.push_back(static_cast<std::uint8_t>((value >> 24) & 0xFFu));
    out.push_back(static_cast<std::uint8_t>((value >> 16) & 0xFFu));
    out.push_back(static_cast<std::uint8_t>((value >> 8) & 0xFFu));
    out.push_back(static_cast<std::uint8_t>(value & 0xFFu));
}

void appendUint64(std::vector<std::uint8_t>& out, std::uint64_t value) {
    for (int shift = 56; shift >= 0; shift -= 8) {
        out.push_back(static_cast<std::uint8_t>((value >> shift) & 0xFFu));
    }
}

std::uint16_t readUint16(const std::uint8_t* data) {
    return static_cast<std::uint16_t>((static_cast<std::uint16_t>(data[0]) << 8) | data[1]);
}

std::uint32_t readUint32(const std::uint8_t* data) {
    return (static_cast<std::uint32_t>(data[0]) << 24) | (static_cast<std::uint32_t>(data[1]) << 16) |
           (static_cast<std::uint32_t>(data[2]) << 8) | static_cast<std::uint32_t>(data[3]);
}

std::uint64_t readUint64(const std::uint8_t* data) {
    std::uint64_t value = 0;
    for (int i = 0; i < 8; ++i) {
        value = (value << 8) | data[i];
    }
    return value;
}

} // namespace

const char* toString(FrameType type) {
    switch (type) {
    case FrameType::Hello:
        return "hello";
    case FrameType::HelloAck:
        return "hello-ack";
    case FrameType::Error:
        return "error";
    case FrameType::Request:
        return "request";
    case FrameType::Response:
        return "response";
    case FrameType::Event:
        return "event";
    }
    return "unknown";
}

const char* toString(ErrorCode code) {
    switch (code) {
    case ErrorCode::None:
        return "none";
    case ErrorCode::Internal:
        return "internal";
    case ErrorCode::VersionMismatch:
        return "version-mismatch";
    case ErrorCode::MessageTooLarge:
        return "message-too-large";
    case ErrorCode::HandshakeTimeout:
        return "handshake-timeout";
    case ErrorCode::Unauthorized:
        return "unauthorized";
    case ErrorCode::RateLimited:
        return "rate-limited";
    case ErrorCode::UnknownCommand:
        return "unknown-command";
    case ErrorCode::InvalidFrame:
        return "invalid-frame";
    case ErrorCode::ConfigRejected:
        return "config-rejected";
    case ErrorCode::ConfigTooLarge:
        return "config-too-large";
    case ErrorCode::UnknownSession:
        return "unknown-session";
    case ErrorCode::SocketUnavailable:
        return "socket-unavailable";
    case ErrorCode::UnsupportedCommand:
        return "unsupported-command";
    }
    return "unknown";
}

const char* toString(CommandId command) {
    switch (command) {
    case CommandId::ListSessions:
        return "list-sessions";
    case CommandId::Connect:
        return "connect";
    case CommandId::Disconnect:
        return "disconnect";
    case CommandId::SessionState:
        return "session-state";
    case CommandId::Ping:
        return "ping";
    }
    return "unknown";
}

const char* toString(SessionStateKind state) {
    switch (state) {
    case SessionStateKind::Disconnected:
        return "disconnected";
    case SessionStateKind::Connecting:
        return "connecting";
    case SessionStateKind::Connected:
        return "connected";
    case SessionStateKind::Disconnecting:
        return "disconnecting";
    case SessionStateKind::Error:
        return "error";
    }
    return "unknown";
}

const Field* findField(const Frame& frame, FieldId id) {
    for (const auto& field : frame.fields) {
        if (field.id == id) {
            return &field;
        }
    }
    return nullptr;
}

void setString(Frame& frame, FieldId id, const std::string& value) {
    Field field;
    field.id = id;
    field.value.assign(value.begin(), value.end());
    frame.fields.push_back(std::move(field));
}

void setUint32(Frame& frame, FieldId id, std::uint32_t value) {
    Field field;
    field.id = id;
    appendUint32(field.value, value);
    frame.fields.push_back(std::move(field));
}

void setUint64(Frame& frame, FieldId id, std::uint64_t value) {
    Field field;
    field.id = id;
    appendUint64(field.value, value);
    frame.fields.push_back(std::move(field));
}

std::string getString(const Frame& frame, FieldId id) {
    const auto* field = findField(frame, id);
    if (!field) {
        return {};
    }
    return std::string(field->value.begin(), field->value.end());
}

std::uint32_t getUint32(const Frame& frame, FieldId id, std::uint32_t fallback) {
    const auto* field = findField(frame, id);
    if (!field || field->value.size() != 4) {
        return fallback;
    }
    return readUint32(field->value.data());
}

std::uint64_t getUint64(const Frame& frame, FieldId id, std::uint64_t fallback) {
    const auto* field = findField(frame, id);
    if (!field || field->value.size() != 8) {
        return fallback;
    }
    return readUint64(field->value.data());
}

bool encodeFrame(const Frame& frame, std::vector<std::uint8_t>& out, std::string& error) {
    for (const auto& field : frame.fields) {
        if (field.value.size() > kMaxFieldValueSize) {
            error = "Поле кадра превышает предельный размер";
            return false;
        }
    }
    return encodeFrameUnchecked(frame, out, error);
}

bool encodeFrameUnchecked(const Frame& frame, std::vector<std::uint8_t>& out, std::string& error) {
    std::vector<std::uint8_t> body;

    for (const auto& field : frame.fields) {
        appendUint16(body, static_cast<std::uint16_t>(field.id));
        appendUint32(body, static_cast<std::uint32_t>(field.value.size()));
        body.insert(body.end(), field.value.begin(), field.value.end());
    }

    out.clear();
    out.reserve(kFrameHeaderSize + body.size());
    appendUint32(out, kFrameMagic);
    appendUint16(out, frame.version);
    appendUint16(out, static_cast<std::uint16_t>(frame.type));
    appendUint32(out, static_cast<std::uint32_t>(body.size()));
    appendUint32(out, frame.sequence);
    out.insert(out.end(), body.begin(), body.end());
    return true;
}

bool decodeFrame(const std::uint8_t* data, std::size_t size, Frame& out, ErrorCode& code,
                 std::string& error) {
    code = ErrorCode::None;
    out.fields.clear();

    if (size < kFrameHeaderSize) {
        code = ErrorCode::InvalidFrame;
        error = "Кадр короче заголовка";
        return false;
    }

    if (readUint32(data) != kFrameMagic) {
        code = ErrorCode::InvalidFrame;
        error = "Магическое число кадра не совпадает";
        return false;
    }

    out.version = readUint16(data + 4);
    if (out.version != kProtocolVersion) {
        code = ErrorCode::VersionMismatch;
        error = "Неподдерживаемая версия протокола: " + std::to_string(out.version);
        return false;
    }

    out.type = static_cast<FrameType>(readUint16(data + 6));
    const auto bodyLength = readUint32(data + 8);
    out.sequence = readUint32(data + 12);

    if (bodyLength > kMaxFrameBodySize) {
        code = ErrorCode::MessageTooLarge;
        error = "Сообщение превышает предельный размер: " + std::to_string(bodyLength) + " байт";
        return false;
    }

    if (size < kFrameHeaderSize + bodyLength) {
        code = ErrorCode::InvalidFrame;
        error = "Тело кадра неполно";
        return false;
    }

    const auto* body = data + kFrameHeaderSize;
    std::size_t offset = 0;
    while (offset < bodyLength) {
        if (bodyLength - offset < 6) {
            code = ErrorCode::InvalidFrame;
            error = "Поле кадра повреждено";
            return false;
        }
        Field field;
        field.id = static_cast<FieldId>(readUint16(body + offset));
        const auto valueLength = readUint32(body + offset + 2);
        offset += 6;
        if (bodyLength - offset < valueLength) {
            code = ErrorCode::InvalidFrame;
            error = "Значение поля кадра неполно";
            return false;
        }
        field.value.assign(body + offset, body + offset + valueLength);
        offset += valueLength;
        out.fields.push_back(std::move(field));
    }

    return true;
}

} // namespace zae::ipc
