#include "zae/ipc/transport.hpp"

#include <cerrno>
#include <csignal>
#include <cstring>
#include <mutex>

#include <poll.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

namespace zae::ipc {
namespace {

/// Отключает аварийное завершение процесса при записи в закрытый сокет.
///
/// Разрыв соединения с помощником — обычная ситуация, а не причина
/// убивать процесс.
void ignoreSigpipe() {
    static std::once_flag flag;
    std::call_once(flag, []() { ::signal(SIGPIPE, SIG_IGN); });
}

/// Заполняет адрес unix-сокета.
bool fillAddress(const std::string& path, sockaddr_un& address, std::string& error) {
    if (path.empty()) {
        error = "Путь к сокету не задан";
        return false;
    }
    if (path.size() + 1 > sizeof(address.sun_path)) {
        error = "Слишком длинный путь к сокету: " + path;
        return false;
    }
    std::memset(&address, 0, sizeof(address));
    address.sun_family = AF_UNIX;
    std::memcpy(address.sun_path, path.c_str(), path.size());
    return true;
}

} // namespace

bool queryPeerCredentials(int fd, PeerCredentials& credentials) {
#if defined(__APPLE__) || defined(__FreeBSD__) || defined(__OpenBSD__) || defined(__NetBSD__)
    uid_t uid = 0;
    gid_t gid = 0;
    if (::getpeereid(fd, &uid, &gid) != 0) {
        return false;
    }
    credentials.uid = uid;
    credentials.gid = gid;
    return true;
#else
    struct ucred credentialsInfo {};
    socklen_t length = sizeof(credentialsInfo);
    if (::getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &credentialsInfo, &length) != 0) {
        return false;
    }
    credentials.uid = credentialsInfo.uid;
    credentials.gid = credentialsInfo.gid;
    return true;
#endif
}

bool createListeningSocket(const std::string& path,
                           int& fd,
                           std::string& error,
                           uid_t ownerUid) {
    ignoreSigpipe();

    sockaddr_un address {};
    if (!fillAddress(path, address, error)) {
        return false;
    }

    fd = ::socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        error = std::string("Не удалось создать сокет: ") + std::strerror(errno);
        return false;
    }

    // Старый сокет мог остаться после аварийного завершения помощника.
    ::unlink(path.c_str());

    if (::bind(fd, reinterpret_cast<sockaddr*>(&address), sizeof(address)) != 0) {
        error = std::string("Не удалось создать сокет ") + path + ": " + std::strerror(errno);
        ::close(fd);
        fd = -1;
        return false;
    }

    // Сокет доступен только владельцу: подключаться может приложение
    // того же пользователя, которому выдано разрешение.
    ::chmod(path.c_str(), 0600);

    if (ownerUid != 0) {
        // Помощник работает от root, а приложение — от обычного
        // пользователя: без передачи владения сокетом приложение не
        // сможет подключиться. Права остаются 0600, поэтому
        // подключиться может только этот пользователь.
        struct stat owner {};
        const bool known = ::stat(path.c_str(), &owner) == 0;
        if (!known || owner.st_uid != ownerUid) {
            if (::chown(path.c_str(), ownerUid, 0) != 0) {
                error = std::string("Не удалось передать сокет пользователю ") +
                        std::to_string(static_cast<unsigned long long>(ownerUid)) + ": " +
                        std::strerror(errno);
                ::close(fd);
                fd = -1;
                ::unlink(path.c_str());
                return false;
            }
        }
    }

    if (::listen(fd, 64) != 0) {
        error = std::string("Не удалось начать прослушивание сокета: ") + std::strerror(errno);
        ::close(fd);
        fd = -1;
        ::unlink(path.c_str());
        return false;
    }

    return true;
}

bool connectUnixSocket(const std::string& path, int& fd, std::string& error) {
    ignoreSigpipe();

    sockaddr_un address {};
    if (!fillAddress(path, address, error)) {
        return false;
    }

    fd = ::socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) {
        error = std::string("Не удалось создать сокет: ") + std::strerror(errno);
        return false;
    }

    if (::connect(fd, reinterpret_cast<sockaddr*>(&address), sizeof(address)) != 0) {
        error = std::string("Сокет помощника недоступен: ") + std::strerror(errno);
        ::close(fd);
        fd = -1;
        return false;
    }

    return true;
}

FrameTransport::FrameTransport(int fd, std::size_t maxBodySize)
    : fd_(fd), maxBodySize_(maxBodySize) {}

FrameTransport::~FrameTransport() {
    close();
}

void FrameTransport::close() {
    if (fd_ >= 0) {
        ::close(fd_);
        fd_ = -1;
    }
}

bool FrameTransport::readExact(std::uint8_t* buffer, std::size_t size, int timeoutMs, bool& closed,
                               std::string& error) {
    std::size_t offset = 0;
    while (offset < size) {
        struct pollfd descriptor {};
        descriptor.fd = fd_;
        descriptor.events = POLLIN;

        const int ready = ::poll(&descriptor, 1, timeoutMs);
        if (ready < 0) {
            if (errno == EINTR) {
                continue;
            }
            error = std::string("Ошибка ожидания данных: ") + std::strerror(errno);
            return false;
        }
        if (ready == 0) {
            error = "Таймаут ожидания данных";
            return false;
        }

        const auto read = ::read(fd_, buffer + offset, size - offset);
        if (read < 0) {
            if (errno == EINTR) {
                continue;
            }
            error = std::string("Ошибка чтения: ") + std::strerror(errno);
            return false;
        }
        if (read == 0) {
            closed = true;
            error = "Соединение закрыто";
            return false;
        }
        offset += static_cast<std::size_t>(read);
    }
    return true;
}

const char* readStatusName(ReadStatus status) {
    switch (status) {
        case ReadStatus::Ok:
            return "прочитан";
        case ReadStatus::Timeout:
            return "таймаут";
        case ReadStatus::Closed:
            return "соединение закрыто";
        case ReadStatus::TooLarge:
            return "сообщение слишком велико";
        case ReadStatus::Invalid:
            return "кадр повреждён";
    }
    return "неизвестно";
}

ReadStatus FrameTransport::readFrame(Frame& frame, int timeoutMs, ErrorCode& code,
                                      std::string& error) {
    code = ErrorCode::None;
    if (fd_ < 0) {
        code = ErrorCode::SocketUnavailable;
        error = "Соединение не открыто";
        return ReadStatus::Closed;
    }

    std::uint8_t header[kFrameHeaderSize];
    bool closed = false;
    if (!readExact(header, sizeof(header), timeoutMs, closed, error)) {
        if (closed) {
            return ReadStatus::Closed;
        }
        code = ErrorCode::Internal;
        if (error == "Таймаут ожидания данных") {
            return ReadStatus::Timeout;
        }
        return ReadStatus::Invalid;
    }

    const auto bodyLength = (static_cast<std::uint32_t>(header[8]) << 24) |
                            (static_cast<std::uint32_t>(header[9]) << 16) |
                            (static_cast<std::uint32_t>(header[10]) << 8) |
                            static_cast<std::uint32_t>(header[11]);

    if (bodyLength > maxBodySize_) {
        code = ErrorCode::MessageTooLarge;
        error = "Сообщение превышает предельный размер: " + std::to_string(bodyLength) + " байт";
        return ReadStatus::TooLarge;
    }

    std::vector<std::uint8_t> buffer(kFrameHeaderSize + bodyLength);
    std::memcpy(buffer.data(), header, sizeof(header));
    if (bodyLength > 0 &&
        !readExact(buffer.data() + kFrameHeaderSize, bodyLength, timeoutMs, closed, error)) {
        if (closed) {
            return ReadStatus::Closed;
        }
        code = ErrorCode::Internal;
        return ReadStatus::Invalid;
    }

    if (!decodeFrame(buffer.data(), buffer.size(), frame, code, error)) {
        return ReadStatus::Invalid;
    }

    return ReadStatus::Ok;
}

bool FrameTransport::writeFrame(const Frame& frame, std::string& error, bool enforceLimits) {
    if (fd_ < 0) {
        error = "Соединение не открыто";
        return false;
    }

    std::vector<std::uint8_t> buffer;
    if (!encodeFrame(frame, buffer, error)) {
        if (!enforceLimits) {
            // Тест намеренно отправляет слишком большой кадр: ограничение
            // обходится, но заголовок остаётся корректным.
            encodeFrameUnchecked(frame, buffer, error);
        } else {
            return false;
        }
    }

    std::size_t offset = 0;
    while (offset < buffer.size()) {
        const auto written = ::write(fd_, buffer.data() + offset, buffer.size() - offset);
        if (written < 0) {
            if (errno == EINTR) {
                continue;
            }
            error = std::string("Ошибка записи: ") + std::strerror(errno);
            return false;
        }
        offset += static_cast<std::size_t>(written);
    }
    return true;
}

} // namespace zae::ipc
