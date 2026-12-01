// IPC-сервер протокола версии 1: приём подключений и обслуживание команд.
//
// Сервер выполняет проверки безопасности:
//   * рукопожатие с объявлением версии и таймаутом;
//   * проверка UID подключившегося процесса;
//   * ограничение частоты подключений и числа команд;
//   * ограничение максимального размера сообщения и конфигурации;
//   * проверка конфигурации по allowlist директив;
//   * запись привилегированных операций в отдельный аудит-журнал.

#pragma once

#include <sys/types.h>

#include <cstddef>
#include <cstdint>
#include <memory>
#include <optional>
#include <string>

#include "zae/ipc/config_policy.hpp"
#include "zae/ipc/logging.hpp"
#include "zae/ipc/protocol.hpp"
#include "zae/ipc/redaction.hpp"
#include "zae/ipc/session_provider.hpp"

namespace zae::ipc {

/// Настройки IPC-сервера.
struct ServerConfig {
    /// Путь unix-сокета.
    std::string socketPath = kDefaultSocketPath;

    /// Разрешённый идентификатор пользователя.
    ///
    /// Если значение задано, подключения других пользователей
    /// отклоняются без передачи данных. Если не задано, ограничение не
    /// применяется (в таком режиме помощник пишет предупреждение в
    /// журнал).
    std::optional<uid_t> allowedUid;

    /// Владелец сокета.
    ///
    /// Помощник работает от root, а приложение — от обычного пользователя,
    /// поэтому владение сокетом передаётся разрешённому пользователю: иначе
    /// приложение не сможет подключиться. По умолчанию совпадает с
    /// allowedUid. Значение задаётся отдельно только в проверках: сокет
    /// должен быть доступен подключившемуся процессу, чтобы проверку
    /// идентификатора можно было наблюдать в ответе протокола, а не по
    /// невозможности подключиться.
    std::optional<uid_t> socketOwnerUid;

    /// Путь обычного журнала (пусто — вывод в поток ошибок).
    std::string logPath;

    /// Путь аудит-журнала (пусто — аудит не ведётся).
    std::string auditPath;

    /// Таймаут рукопожатия, миллисекунды.
    int handshakeTimeoutMs = kDefaultHandshakeTimeoutMs;

    /// Таймаут ожидания команды, миллисекунды.
    int commandTimeoutMs = kDefaultRequestTimeoutMs;

    /// Предельный размер тела кадра.
    std::size_t maxFrameBodySize = kMaxFrameBodySize;

    /// Предельный размер конфигурации.
    std::size_t maxConfigBytes = kMaxConfigBytes;

    /// Редактор секретов журналов.
    ///
    /// Если задан, сервер использует его. Это позволяет общему редактору
    /// использоваться и помощником (события сессий), и сервером.
    std::shared_ptr<SecretRedactor> redactor;

    /// Аудит-журнал привилегированных операций.
    ///
    /// Если задан, сервер использует его: так помощник может дописывать
    /// в тот же журнал результаты подключения, приходящие от сессий.
    std::shared_ptr<AuditLog> audit;

    /// Сколько подключений разрешено за окно частоты.
    int maxConnectionsPerWindow = kDefaultMaxConnectionsPerWindow;

    /// Окно ограничения частоты подключений, миллисекунды.
    int connectionWindowMs = kDefaultConnectionWindowMs;

    /// Сколько команд в секунду допускается на одном соединении.
    int maxCommandsPerSecond = kDefaultMaxCommandsPerSecond;
};

/// Сервер защищённого IPC-протокола версии 1.
class IpcServer {
  public:
    /// Создаёт сервер.
    IpcServer(ServerConfig config, std::shared_ptr<SessionProvider> provider);

    ~IpcServer();

    IpcServer(const IpcServer&) = delete;
    IpcServer& operator=(const IpcServer&) = delete;

    /// Создаёт сокет и начинает принимать подключения.
    bool start(std::string& error);

    /// Останавливает сервер и закрывает все соединения.
    void stop();

    /// Сообщает, запущен ли сервер.
    bool running() const;

    /// Блокирует вызывающий поток до остановки сервера.
    void wait();

    /// Возвращает число активных соединений.
    std::size_t activeConnections() const;

    /// Возвращает число обработанных команд.
    std::uint64_t handledCommands() const;

    /// Возвращает число отклонённых подключений.
    std::uint64_t rejectedConnections() const;

    /// Обычный журнал сервера.
    Logger& logger();

    /// Аудит-журнал сервера.
    AuditLog& audit();

    /// Редактор секретов журналов.
    SecretRedactor& redactor();

  private:
    struct Impl;
    std::unique_ptr<Impl> impl_;
};

} // namespace zae::ipc
