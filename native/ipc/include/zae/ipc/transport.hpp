// Транспорт протокола: работа с unix-сокетом и чтение/запись кадров.

#pragma once

#include <sys/types.h>

#include <cstdint>
#include <string>
#include <vector>

#include "zae/ipc/frame.hpp"

namespace zae::ipc {

/// Результат чтения кадра.
enum class ReadStatus {
    /// Кадр прочитан.
    Ok,
    /// Данных не было за отведённое время.
    Timeout,
    /// Соединение закрыто.
    Closed,
    /// Кадр превышает предельный размер.
    TooLarge,
    /// Кадр повреждён.
    Invalid,
};

/// Имя результата чтения для журналов и диагностики.
const char* readStatusName(ReadStatus status);

/// Идентификатор подключившегося процесса.
struct PeerCredentials {
    /// Идентификатор пользователя.
    uid_t uid = 0;

    /// Идентификатор группы.
    gid_t gid = 0;
};

/// Возвращает учётные данные подключившегося процесса.
///
/// На macOS и BSD используется getpeereid(), на Linux — SO_PEERCRED.
/// Если определить учётные данные не удалось, возвращается false.
bool queryPeerCredentials(int fd, PeerCredentials& credentials);

/// Создаёт слушающий unix-сокет.
///
/// Каталог сокета должен существовать. Старый сокет по тому же пути
/// удаляется. Права на сокет выставляются в 0600: подключаться может
/// только владелец.
///
/// @param ownerUid пользователь, которому принадлежит сокет. Помощник
///   работает от root, а приложение — от обычного пользователя, поэтому
///   сокет передаётся ему: иначе приложение не сможет подключиться.
///   Значение 0 оставляет сокет владельцу процесса.
bool createListeningSocket(const std::string& path,
                            int& fd,
                            std::string& error,
                            uid_t ownerUid = 0);

/// Создаёт unix-сокет и подключается к помощнику.
///
/// Возвращает false, если сокет недоступен (помощник не запущен).
bool connectUnixSocket(const std::string& path, int& fd, std::string& error);

/// Обмен кадрами по одному сокету.
class FrameTransport {
  public:
    /// Создаёт транспорт поверх сокета.
    ///
    /// maxBodySize ограничивает размер тела кадра: тело большего размера
    /// не читается, соединение закрывается.
    explicit FrameTransport(int fd, std::size_t maxBodySize = kMaxFrameBodySize);
    ~FrameTransport();

    FrameTransport(const FrameTransport&) = delete;
    FrameTransport& operator=(const FrameTransport&) = delete;

    /// Читает один кадр с таймаутом.
    ///
    /// Таймаут применяется к каждому чтению (заголовок и тело по
    /// отдельности), поэтому клиент, который замолчал посреди кадра,
    /// не держит соединение бесконечно.
    ReadStatus readFrame(Frame& frame, int timeoutMs, ErrorCode& code, std::string& error);

    /// Пишет кадр.
    ///
    /// При enforceLimits = false ограничение размера тела не проверяется:
    /// так тест может отправить заведомо большой кадр и проверить
    /// реакцию помощника.
    bool writeFrame(const Frame& frame, std::string& error, bool enforceLimits = true);

    /// Закрывает соединение.
    void close();

    /// Возвращает дескриптор сокета.
    int fd() const { return fd_; }

    /// Сообщает, закрыто ли соединение.
    bool closed() const { return fd_ < 0; }

  private:
    bool readExact(std::uint8_t* buffer, std::size_t size, int timeoutMs, bool& closed,
                   std::string& error);

    int fd_ = -1;
    std::size_t maxBodySize_ = kMaxFrameBodySize;
};

} // namespace zae::ipc
