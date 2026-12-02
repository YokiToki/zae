#include "zae/ipc/server.hpp"

#include <atomic>
#include <chrono>
#include <cstring>
#include <deque>
#include <map>
#include <mutex>
#include <set>
#include <thread>
#include <vector>

#include <errno.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>

#include "zae/ipc/frame.hpp"
#include "zae/ipc/transport.hpp"

namespace zae::ipc {
namespace {

using Clock = std::chrono::steady_clock;

/// Имя помощника в рукопожатии.
constexpr const char* kServerName = "zae-helper";

std::string uidToString(uid_t uid) {
    return std::to_string(static_cast<unsigned long long>(uid));
}

/// Соединяет строки списка через запятую.
///
/// Так списки адресов и маршрутов передаются одним строковым полем: протокол
/// версии 1 не имеет типизированных массивов, а разбор по запятой однозначен
/// для адресов и маршрутов.
std::string joinStrings(const std::vector<std::string>& values) {
    std::string result;
    for (const auto& value : values) {
        if (!result.empty()) {
            result += ',';
        }
        result += value;
    }
    return result;
}

} // namespace

struct IpcServer::Impl {
    explicit Impl(ServerConfig serverConfig, std::shared_ptr<SessionProvider> sessionProvider)
        : config(std::move(serverConfig)), provider(std::move(sessionProvider)),
          logger(config.logPath), policy(config.maxConfigBytes) {
        if (config.redactor) {
            redactor = config.redactor;
        } else {
            redactor = std::make_shared<SecretRedactor>();
        }
        if (config.audit) {
            audit = config.audit;
        } else {
            audit = std::make_shared<AuditLog>(config.auditPath);
        }
        logger.setRedactor(redactor);
        audit->setRedactor(redactor);
    }

    ServerConfig config;
    std::shared_ptr<SessionProvider> provider;
    std::shared_ptr<SecretRedactor> redactor;
    Logger logger;
    std::shared_ptr<AuditLog> audit;
    ConfigPolicy policy;

    std::atomic<bool> running{false};
    std::atomic<bool> stopping{false};
    int listenFd = -1;
    std::thread acceptThread;
    std::vector<std::thread> connectionThreads;

    mutable std::mutex mutex;
    std::set<int> clientFds;
    std::map<uid_t, std::deque<Clock::time_point>> connectionAttempts;

    std::atomic<std::size_t> activeConnections{0};
    std::atomic<std::uint64_t> handledCommands{0};
    std::atomic<std::uint64_t> rejectedConnections{0};

    /// Проверяет частоту подключений для указанного пользователя.
    bool allowConnection(uid_t uid) {
        const auto now = Clock::now();
        const auto window = std::chrono::milliseconds(config.connectionWindowMs);

        std::lock_guard<std::mutex> lock(mutex);

        // Записи пользователей, у которых окно давно опустело, больше не
        // нужны: иначе счётчик разрастается числом всех, кто однажды
        // обратился к помощнику.
        for (auto it = connectionAttempts.begin(); it != connectionAttempts.end();) {
            while (!it->second.empty() && now - it->second.front() > window) {
                it->second.pop_front();
            }
            it = it->second.empty() ? connectionAttempts.erase(it) : std::next(it);
        }

        auto& attempts = connectionAttempts[uid];

        if (config.maxConnectionsPerWindow <= 0 ||
            static_cast<int>(attempts.size()) >= config.maxConnectionsPerWindow) {
            return false;
        }
        attempts.push_back(now);
        return true;
    }

    void registerClient(int fd) {
        std::lock_guard<std::mutex> lock(mutex);
        clientFds.insert(fd);
    }

    void unregisterClient(int fd) {
        std::lock_guard<std::mutex> lock(mutex);
        clientFds.erase(fd);
    }

    void shutdownClients() {
        std::lock_guard<std::mutex> lock(mutex);
        for (const auto fd : clientFds) {
            ::shutdown(fd, SHUT_RDWR);
        }
    }

    /// Снимает клиента с учёта при выходе из обработки соединения.
    ///
    /// Регистрация снимается всегда, даже если обслуживание соединения
    /// прервалось исключением: иначе в учёте останется закрытый
    /// дескриптор, который может достаться следующему соединению.
    class ClientRegistration {
      public:
        ClientRegistration(Impl& impl, int fd) : impl_(impl), fd_(fd) {
            impl_.registerClient(fd_);
        }

        ~ClientRegistration() {
            impl_.unregisterClient(fd_);
        }

        ClientRegistration(const ClientRegistration&) = delete;
        ClientRegistration& operator=(const ClientRegistration&) = delete;

      private:
        Impl& impl_;
        int fd_;
    };

    /// Отправляет кадр с ошибкой.
    bool sendError(FrameTransport& transport, std::uint32_t& sequence, ErrorCode code,
                   const std::string& message) {
        Frame frame;
        frame.type = FrameType::Error;
        frame.version = kProtocolVersion;
        frame.sequence = ++sequence;
        setUint32(frame, FieldId::ErrorCode, static_cast<std::uint32_t>(code));
        setString(frame, FieldId::Message, message);

        std::string error;
        return transport.writeFrame(frame, error);
    }

    /// Принимает подключение: проверяет UID, частоту и обслуживает сокет.
    void handleConnection(int fd) {
        try {
            handleConnectionImpl(fd);
        } catch (const std::exception& e) {
            // Ошибка при обслуживании одного подключения не должна уносить
            // помощник: иначе один неверный запрос погасил бы службу
            // вместе со сторожевым механизмом DNS.
            logger.error(std::string("необработанная ошибка при обслуживании подключения: ") +
                         e.what());
        } catch (...) {
            logger.error("необработанная ошибка при обслуживании подключения");
        }
    }

    /// Тело обработки подключения.
    void handleConnectionImpl(int fd) {
        PeerCredentials credentials {};
        const bool known = queryPeerCredentials(fd, credentials);
        const uid_t uid = known ? credentials.uid : 0;

        if (!known) {
            logger.warn("Не удалось определить UID подключившегося процесса");
        }

        if (config.allowedUid.has_value() && (!known || credentials.uid != *config.allowedUid)) {
            // Подключение отклоняется без передачи данных.
            rejectedConnections.fetch_add(1);
            logger.warn("Подключение отклонено: uid=" + uidToString(uid) +
                        " не имеет разрешения на доступ к помощнику");
            audit->record("ipc-connect", "rejected", "uid не имеет разрешения", uid);
            {
                // Ответ с причиной: приложение покажет пользователю
                // понятное сообщение, а не «помощник недоступен».
                // Данных сессии при этом не передаётся.
                FrameTransport transport(fd, config.maxFrameBodySize);
                std::uint32_t sequence = 0;
                sendError(transport, sequence, ErrorCode::Unauthorized,
                          "Подключение отклонено: пользователь не имеет разрешения "
                          "на работу с помощником");
            }
            // Дескриптор закрывает транспорт: повторное закрытие освободило бы
            // номер, который успеет получить следующее соединение.
            activeConnections.fetch_sub(1);
            return;
        }

        if (!allowConnection(uid)) {
            rejectedConnections.fetch_add(1);
            logger.warn("Превышен предел частоты подключений для uid=" + uidToString(uid));
            audit->record("ipc-connect", "rejected", "превышен предел частоты подключений", uid);
            {
                FrameTransport transport(fd, config.maxFrameBodySize);
                std::uint32_t sequence = 0;
                sendError(transport, sequence, ErrorCode::RateLimited,
                          "Превышен предел частоты подключений: не более " +
                              std::to_string(config.maxConnectionsPerWindow) + " подключений за " +
                              std::to_string(config.connectionWindowMs / 1000) + " с");
            }
            activeConnections.fetch_sub(1);
            return;
        }

        {
            // Транспорт объявлен раньше регистрации: объекты уничтожаются в
            // обратном порядке, поэтому клиент снимается с учёта до
            // закрытия дескриптора. Иначе в учёте остаётся уже закрытый
            // номер, который может достаться другому соединению.
            FrameTransport transport(fd, config.maxFrameBodySize);
            ClientRegistration registration(*this, fd);
            serve(transport, uid);
        }
        activeConnections.fetch_sub(1);
    }

    /// Обслуживает одно соединение: рукопожатие и цикл команд.
    void serve(FrameTransport& transport, uid_t uid) {
        std::uint32_t sequence = 0;
        Frame frame;
        ErrorCode code = ErrorCode::None;
        std::string error;

        const auto status =
            transport.readFrame(frame, config.handshakeTimeoutMs, code, error);

        if (status == ReadStatus::Timeout) {
            logger.warn("Рукопожатие не получено за отведённое время");
            audit->record("ipc-handshake", "rejected", "таймаут рукопожатия", uid);
            sendError(transport, sequence, ErrorCode::HandshakeTimeout,
                      "Рукопожатие не получено за отведённое время");
            return;
        }

        if (status == ReadStatus::TooLarge) {
            logger.warn("Рукопожатие превышает предельный размер сообщения");
            audit->record("ipc-handshake", "rejected", "превышен размер сообщения", uid);
            sendError(transport, sequence, ErrorCode::MessageTooLarge,
                      "Сообщение превышает предельный размер: " + error);
            return;
        }

        if (status == ReadStatus::Invalid && code == ErrorCode::VersionMismatch) {
            logger.warn("Несовместимая версия протокола");
            audit->record("ipc-handshake", "rejected", "несовместимая версия протокола", uid);
            sendError(transport, sequence, ErrorCode::VersionMismatch,
                      "Несовместимая версия протокола: помощник поддерживает версию " +
                          std::to_string(kProtocolVersion));
            return;
        }

        if (status != ReadStatus::Ok) {
            // Причина обязана попасть в журнал: раньше соединение закрывалось
            // молча, и по выводу сборки было невозможно понять, почему
            // клиенту отказали.
            logger.warn(std::string("Рукопожатие не прочитано: ") + readStatusName(status) +
                        (error.empty() ? "" : ", причина: " + error));
            audit->record("ipc-handshake", "rejected", "рукопожатие не прочитано", uid);
            return;
        }

        if (frame.type != FrameType::Hello) {
            logger.warn("Первым кадром должен быть hello");
            sendError(transport, sequence, ErrorCode::InvalidFrame,
                      "Ожидается рукопожатие (hello)");
            return;
        }

        Frame ack;
        ack.type = FrameType::HelloAck;
        ack.version = kProtocolVersion;
        ack.sequence = ++sequence;
        setString(ack, FieldId::ServerName, kServerName);
        setUint32(ack, FieldId::ProtocolVersion, kProtocolVersion);
        if (!transport.writeFrame(ack, error)) {
            logger.warn("Не удалось отправить подтверждение рукопожатия: " + error);
            return;
        }

        // Счётчик команд в текущем окне (одна секунда).
        int commandsInWindow = 0;
        auto windowStart = Clock::now();

        while (!stopping.load()) {
            const auto readStatus =
                transport.readFrame(frame, config.commandTimeoutMs, code, error);

            if (readStatus == ReadStatus::Timeout) {
                continue;
            }
            if (readStatus == ReadStatus::Closed) {
                break;
            }
            if (readStatus == ReadStatus::TooLarge) {
                // Соединение закрывается, состояние системы не меняется.
                logger.warn("Сообщение превышает предельный размер, соединение закрыто");
                audit->record("ipc-command", "rejected", "превышен размер сообщения", uid);
                sendError(transport, sequence, ErrorCode::MessageTooLarge,
                          "Сообщение превышает предельный размер: " + error);
                break;
            }
            if (readStatus == ReadStatus::Invalid) {
                sendError(transport, sequence,
                          code == ErrorCode::None ? ErrorCode::InvalidFrame : code, error);
                break;
            }

            if (frame.type != FrameType::Request) {
                sendError(transport, sequence, ErrorCode::InvalidFrame, "Ожидается запрос");
                break;
            }

            const auto now = Clock::now();
            if (now - windowStart >= std::chrono::seconds(1)) {
                windowStart = now;
                commandsInWindow = 0;
            }
            ++commandsInWindow;
            if (config.maxCommandsPerSecond > 0 && commandsInWindow > config.maxCommandsPerSecond) {
                sendError(transport, sequence, ErrorCode::RateLimited,
                          "Превышен предел числа команд в секунду (" +
                              std::to_string(config.maxCommandsPerSecond) + ")");
                continue;
            }

            handleRequest(transport, frame, sequence, uid);
        }
    }

    /// Обрабатывает один запрос клиента.
    void handleRequest(FrameTransport& transport, const Frame& request, std::uint32_t& sequence,
                       uid_t uid) {
        const auto commandValue = getUint32(request, FieldId::CommandId, 0);
        const auto command = static_cast<CommandId>(commandValue);
        handledCommands.fetch_add(1);

        Frame response;
        response.type = FrameType::Response;
        response.version = kProtocolVersion;
        setUint32(response, FieldId::CommandId, commandValue);

        switch (command) {
        case CommandId::Ping:
            setUint32(response, FieldId::Status, 0);
            break;

        case CommandId::ListSessions: {
            setUint32(response, FieldId::Status, 0);
            if (provider) {
                for (const auto& session : provider->listSessions()) {
                    appendSession(response, session);
                }
            }
            break;
        }

        case CommandId::SessionState: {
            const auto sessionId = getString(request, FieldId::SessionId);
            bool found = false;
            if (provider) {
                for (const auto& session : provider->listSessions()) {
                    if (session.id == sessionId) {
                        appendSession(response, session);
                        found = true;
                        break;
                    }
                }
            }
            if (!found) {
                setUint32(response, FieldId::Status,
                          static_cast<std::uint32_t>(ErrorCode::UnknownSession));
                setString(response, FieldId::Message, "Сессия не найдена: " + sessionId);
                audit->record("session-state", "rejected", "сессия не найдена", uid);
            } else {
                setUint32(response, FieldId::Status, 0);
            }
            break;
        }

        case CommandId::Connect: {
            ConnectRequest connectRequest;
            connectRequest.profileId = getString(request, FieldId::ProfileId);
            connectRequest.config = getString(request, FieldId::Config);
            connectRequest.username = getString(request, FieldId::Username);
            connectRequest.password = getString(request, FieldId::Password);
            connectRequest.challengeResponse = getString(request, FieldId::ChallengeResponse);
            connectRequest.peerUid = uid;

            // Секреты регистрируются до любых записей в журналы: после
            // этого ни пароль, ни ответ на challenge, ни содержимое
            // приватного ключа не попадут в файлы журналов.
            redactor->addSecret(connectRequest.password);
            redactor->addSecret(connectRequest.challengeResponse);
            for (const auto& secret : SecretRedactor::extractConfigSecrets(connectRequest.config)) {
                redactor->addSecret(secret);
            }

            const auto validation = policy.validate(connectRequest.config);
            if (!validation.valid) {
                setUint32(response, FieldId::Status, static_cast<std::uint32_t>(validation.code));
                setString(response, FieldId::Message, validation.error);
                logger.warn("Конфигурация отклонена: " + validation.error);
                audit->record("connect", "rejected", validation.error, uid);
                break;
            }

            if (!provider) {
                setUint32(response, FieldId::Status,
                          static_cast<std::uint32_t>(ErrorCode::Internal));
                setString(response, FieldId::Message, "Помощник не может управлять сессиями");
                audit->record("connect", "failed", "менеджер сессий недоступен", uid);
                break;
            }

            std::string sessionId;
            std::string reason;
            if (!provider->startSession(connectRequest, sessionId, reason)) {
                setUint32(response, FieldId::Status,
                          static_cast<std::uint32_t>(ErrorCode::Internal));
                setString(response, FieldId::Message,
                          reason.empty() ? "Не удалось установить соединение" : reason);
                logger.warn("Соединение не установлено: " + reason);
                audit->record("connect", "failed", reason, uid);
                break;
            }

            setUint32(response, FieldId::Status, 0);
            setString(response, FieldId::SessionId, sessionId);
            logger.info("Установлено соединение: сессия " + sessionId + ", профиль " +
                        connectRequest.profileId);
            audit->record("connect", "success", "профиль=" + connectRequest.profileId, uid);
            break;
        }

        case CommandId::Disconnect: {
            const auto sessionId = getString(request, FieldId::SessionId);
            if (!provider) {
                setUint32(response, FieldId::Status,
                          static_cast<std::uint32_t>(ErrorCode::Internal));
                setString(response, FieldId::Message, "Помощник не может управлять сессиями");
                break;
            }

            std::string reason;
            if (!provider->stopSession(sessionId, reason)) {
                setUint32(response, FieldId::Status,
                          static_cast<std::uint32_t>(ErrorCode::UnknownSession));
                setString(response, FieldId::Message,
                          reason.empty() ? ("Сессия не найдена: " + sessionId) : reason);
                audit->record("disconnect", "rejected", reason, uid);
                break;
            }

            setUint32(response, FieldId::Status, 0);
            logger.info("Соединение закрыто: сессия " + sessionId);
            audit->record("disconnect", "success", "сессия=" + sessionId, uid);
            break;
        }

        default:
            setUint32(response, FieldId::Status,
                      static_cast<std::uint32_t>(ErrorCode::UnknownCommand));
            setString(response, FieldId::Message,
                      "Неизвестная команда: " + std::to_string(commandValue));
            break;
        }

        response.sequence = ++sequence;
        std::string error;
        if (!transport.writeFrame(response, error)) {
            logger.warn("Не удалось отправить ответ: " + error);
        }
    }

    /// Добавляет сведения о сессии в ответ.
    static void appendSession(Frame& response, const SessionInfo& session) {
        setString(response, FieldId::SessionId, session.id);
        setString(response, FieldId::SessionProfileId, session.profileId);
        setUint32(response, FieldId::SessionState, static_cast<std::uint32_t>(session.state));
        setUint64(response, FieldId::BytesIn, session.bytesIn);
        setUint64(response, FieldId::BytesOut, session.bytesOut);

        // Сведения о туннеле: без них клиент не может отличить туннель ZAE
        // от других туннелей на той же машине.
        setString(response, FieldId::TunnelInterface, session.tunnel.interfaceName);
        setString(response, FieldId::TunnelDnsState, session.tunnel.dnsState);
        setString(response, FieldId::TunnelDnsServers,
                  joinStrings(session.tunnel.dnsServers));
        setString(response, FieldId::TunnelAddresses, joinStrings(session.tunnel.addresses));
        setString(response, FieldId::TunnelRoutes, joinStrings(session.tunnel.routes));
        setUint32(response, FieldId::TunnelMtu, session.tunnel.mtu);
    }
};

IpcServer::IpcServer(ServerConfig config, std::shared_ptr<SessionProvider> provider)
    : impl_(std::make_unique<Impl>(std::move(config), std::move(provider))) {}

IpcServer::~IpcServer() {
    stop();
}

bool IpcServer::start(std::string& error) {
    if (impl_->running.load()) {
        return true;
    }

    // Сокет передаётся пользователю, которому выдано разрешение:
    // помощник работает от root, а приложение — от обычного пользователя.
    const uid_t ownerUid = impl_->config.socketOwnerUid.value_or(
        impl_->config.allowedUid.value_or(0));
    if (!createListeningSocket(impl_->config.socketPath, impl_->listenFd, error, ownerUid)) {
        return false;
    }

    impl_->stopping.store(false);
    impl_->running.store(true);

    impl_->logger.info("IPC-сервер запущен, сокет: " + impl_->config.socketPath +
                       ", pid: " + std::to_string(static_cast<long>(::getpid())));
    if (!impl_->config.allowedUid.has_value()) {
        impl_->logger.warn(
            "Ограничение по UID не настроено: подключаться может любой пользователь");
    } else {
        impl_->logger.info("Разрешённый пользователь: uid=" + uidToString(*impl_->config.allowedUid));
    }

    impl_->acceptThread = std::thread([this]() {
        while (!impl_->stopping.load()) {
            try {
                struct pollfd descriptor {};
                descriptor.fd = impl_->listenFd;
                descriptor.events = POLLIN;

                const int ready = ::poll(&descriptor, 1, 200);
                if (ready < 0) {
                    if (errno == EINTR) {
                        continue;
                    }
                    break;
                }
                if (ready == 0) {
                    continue;
                }

                const int clientFd = ::accept(impl_->listenFd, nullptr, nullptr);
                if (clientFd < 0) {
                    if (errno == EINTR || errno == EAGAIN) {
                        continue;
                    }
                    break;
                }

                impl_->activeConnections.fetch_add(1);
                impl_->connectionThreads.emplace_back(
                    [this, clientFd]() { impl_->handleConnection(clientFd); });
            } catch (const std::exception& e) {
                impl_->logger.error(std::string("ошибка в потоке приёма подключений: ") +
                                   e.what());
            } catch (...) {
                impl_->logger.error("ошибка в потоке приёма подключений");
            }
        }
    });

    return true;
}

void IpcServer::stop() {
    if (!impl_->running.exchange(false)) {
        return;
    }

    impl_->stopping.store(true);
    impl_->shutdownClients();

    if (impl_->listenFd >= 0) {
        ::close(impl_->listenFd);
        impl_->listenFd = -1;
    }

    if (impl_->acceptThread.joinable()) {
        impl_->acceptThread.join();
    }

    for (auto& thread : impl_->connectionThreads) {
        if (thread.joinable()) {
            thread.join();
        }
    }
    impl_->connectionThreads.clear();

    if (!impl_->config.socketPath.empty()) {
        ::unlink(impl_->config.socketPath.c_str());
    }

    impl_->logger.info("IPC-сервер остановлен");
}

bool IpcServer::running() const {
    return impl_->running.load();
}

void IpcServer::wait() {
    while (impl_->running.load()) {
        std::this_thread::sleep_for(std::chrono::milliseconds(200));
    }
}

std::size_t IpcServer::activeConnections() const {
    return impl_->activeConnections.load();
}

std::uint64_t IpcServer::handledCommands() const {
    return impl_->handledCommands.load();
}

std::uint64_t IpcServer::rejectedConnections() const {
    return impl_->rejectedConnections.load();
}

Logger& IpcServer::logger() {
    return impl_->logger;
}

AuditLog& IpcServer::audit() {
    return *impl_->audit;
}

SecretRedactor& IpcServer::redactor() {
    return *impl_->redactor;
}

} // namespace zae::ipc
