#include "ipc_service.hpp"

#include <atomic>
#include <chrono>
#include <csignal>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <sstream>
#include <string>
#include <thread>

#include <arpa/inet.h>
#include <netdb.h>
#include <sys/socket.h>
#include <unistd.h>

#include "zae/core/mac_dns.hpp"
#include "zae/core/mac_kill_switch.hpp"
#include "zae/core/mac_tun_adapter.hpp"
#include "zae/core/session_manager.hpp"
#include "zae/ipc/server.hpp"


namespace zae::helper {
namespace {

std::atomic<bool> g_serviceInterrupted{false};

extern "C" void handleServiceSignal(int) {
    g_serviceInterrupted.store(true);
}

/// Файл с идентификатором разрешённого пользователя.
///
/// Его записывает установщик помощника (native/scripts/install-helper.sh).
constexpr const char* kAllowedUidPath = "/var/run/zae/allowed-uid";

/// Имя переменной окружения с идентификатором разрешённого пользователя.
constexpr const char* kAllowedUidEnvironment = "ZAE_ALLOWED_UID";

/// Читает идентификатор пользователя из файла.
std::optional<uid_t> readUidFromFile(const std::string& path) {
    std::ifstream file(path);
    if (!file) {
        return std::nullopt;
    }

    std::string text;
    std::getline(file, text);
    if (text.empty()) {
        return std::nullopt;
    }

    try {
        const auto value = std::stol(text);
        if (value < 0) {
            return std::nullopt;
        }
        return static_cast<uid_t>(value);
    } catch (const std::exception&) {
        return std::nullopt;
    }
}

/// Определяет разрешённого пользователя.
std::optional<uid_t> resolveAllowedUid(const std::optional<uid_t>& fromArguments) {
    if (fromArguments.has_value()) {
        return fromArguments;
    }

    if (const char* value = std::getenv(kAllowedUidEnvironment); value != nullptr) {
        try {
            const auto parsed = std::stol(value);
            if (parsed >= 0) {
                return static_cast<uid_t>(parsed);
            }
        } catch (const std::exception&) {
            // Значение переменной не разобрано: идём к следующему источнику.
        }
    }

    return readUidFromFile(kAllowedUidPath);
}

/// Переводит состояние ядра в состояние протокола.
zae::ipc::SessionStateKind toProtocolState(zae::core::SessionState state) {
    switch (state) {
    case zae::core::SessionState::Disconnected:
        return zae::ipc::SessionStateKind::Disconnected;
    case zae::core::SessionState::Connecting:
        return zae::ipc::SessionStateKind::Connecting;
    case zae::core::SessionState::Connected:
        return zae::ipc::SessionStateKind::Connected;
    case zae::core::SessionState::Disconnecting:
        return zae::ipc::SessionStateKind::Disconnecting;
    case zae::core::SessionState::Error:
        return zae::ipc::SessionStateKind::Error;
    }
    return zae::ipc::SessionStateKind::Error;
}

/// Адрес и порт сервера VPN из конфигурации профиля.
struct Endpoint {
    std::string host;
    std::uint16_t port = 1194;
};

/// Разбирает директиву `remote` конфигурации профиля.
///
/// Возвращает первый адрес сервера: kill switch разрешает трафик только к
/// нему, иначе туннель не сможет восстановиться.
Endpoint parseEndpoint(const std::string& config) {
    Endpoint endpoint;

    std::istringstream stream(config);
    std::string line;
    bool insideInlineBlock = false;

    while (std::getline(stream, line)) {
        const auto trimmed = line.find_first_not_of(" \t\r");
        if (trimmed == std::string::npos) {
            continue;
        }

        const auto text = line.substr(trimmed);
        if (!text.empty() && text.front() == '<') {
            if (text.find("</") == std::string::npos) {
                insideInlineBlock = true;
            }
            continue;
        }
        if (insideInlineBlock) {
            if (text.rfind("</", 0) == 0) {
                insideInlineBlock = false;
            }
            continue;
        }

        std::istringstream directiveStream(text);
        std::string directive;
        directiveStream >> directive;
        if (directive != "remote") {
            continue;
        }

        std::string host;
        std::string port;
        directiveStream >> host >> port;
        if (host.empty()) {
            continue;
        }

        endpoint.host = host;
        if (!port.empty()) {
            try {
                const auto parsed = std::stoul(port);
                if (parsed > 0 && parsed <= 65535) {
                    endpoint.port = static_cast<std::uint16_t>(parsed);
                }
            } catch (const std::exception&) {
                // Порт не разобран: используется значение по умолчанию.
            }
        }
        break;
    }

    return endpoint;
}

/// Разрешает имя сервера VPN в IP-адрес.
///
/// Правила kill switch должны указывать адрес: pf не умеет разрешать имена.
/// Разрешение выполняется до подключения, когда системный DNS ещё работает.
std::string resolveHost(const std::string& host) {
    if (host.empty()) {
        return host;
    }

    addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = SOCK_DGRAM;

    addrinfo* result = nullptr;
    if (::getaddrinfo(host.c_str(), nullptr, &hints, &result) != 0 || result == nullptr) {
        return host;
    }

    std::string address;
    char buffer[INET6_ADDRSTRLEN] = {0};
    if (result->ai_family == AF_INET) {
        const auto* ipv4 = reinterpret_cast<sockaddr_in*>(result->ai_addr);
        if (::inet_ntop(AF_INET, &ipv4->sin_addr, buffer, sizeof(buffer)) != nullptr) {
            address = buffer;
        }
    } else if (result->ai_family == AF_INET6) {
        const auto* ipv6 = reinterpret_cast<sockaddr_in6*>(result->ai_addr);
        if (::inet_ntop(AF_INET6, &ipv6->sin6_addr, buffer, sizeof(buffer)) != nullptr) {
            address = buffer;
        }
    }

    ::freeaddrinfo(result);
    return address.empty() ? host : address;
}

/// Адаптер менеджера сессий для IPC-обработчика.
///
/// IPC-слой работает с абстракцией SessionProvider и не знает о
/// zae::core::SessionManager: так менеджер сессий можно менять
/// независимо от протокола.
class SessionManagerProvider : public zae::ipc::SessionProvider {
  public:
    SessionManagerProvider(zae::core::SessionManager& manager,
                           std::shared_ptr<zae::ipc::SecretRedactor> redactor,
                           std::shared_ptr<zae::ipc::AuditLog> audit,
                           std::shared_ptr<zae::core::macpf::KillSwitch> killSwitch)
        : manager_(manager),
          redactor_(std::move(redactor)),
          audit_(std::move(audit)),
          killSwitch_(std::move(killSwitch)) {}

    std::vector<zae::ipc::SessionInfo> listSessions() override {
        std::vector<zae::ipc::SessionInfo> result;

        for (const auto& [sessionId, session] : manager_.sessions()) {
            if (!session) {
                continue;
            }
            zae::ipc::SessionInfo info;
            info.id = sessionId;
            info.profileId = profileIdOf(sessionId);
            info.state = toProtocolState(session->state());
            const auto stats = session->stats();
            info.bytesIn = stats.bytesIn;
            info.bytesOut = stats.bytesOut;

            // Сведения о туннеле: клиент по ним отличает туннель ZAE от
            // других туннелей, поднятых на той же машине.
            const auto tunnel = session->tunnelInfo();
            info.tunnel.interfaceName = tunnel.interfaceName;
            info.tunnel.dnsState = tunnel.dnsState;
            info.tunnel.dnsServers = tunnel.dnsServers;
            info.tunnel.addresses = tunnel.addresses;
            info.tunnel.routes = tunnel.routes;
            info.tunnel.mtu = static_cast<std::uint32_t>(tunnel.mtu > 0 ? tunnel.mtu : 0);

            result.push_back(std::move(info));
        }

        return result;
    }

    bool startSession(const zae::ipc::ConnectRequest& request, std::string& sessionId,
                      std::string& reason) override {
        // События сессии пишутся в журнал без секретов.
        zae::core::SessionOptions options;

        // Намерение по IPv6 разбирается из конфигурации профиля:
        // разрешение IPv6 даёт только пользователь и только явно.
        const auto ipv6Intent = zae::core::parseIpv6Intent(request.config);

        auto adapter = std::make_shared<zae::core::MacTunAdapter>();
        adapter->setIpv6OptIn(ipv6Intent.optIn);
        adapter->setIpv6BlockRequested(ipv6Intent.blockRequested);
        if (killSwitch_) {
            adapter->setKillSwitch(killSwitch_);
        }
        options.tun = adapter;

        // Kill switch включается для сессии: адрес сервера нужен, чтобы
        // трафик к нему остался разрешённым (иначе туннель не восстановится).
        Endpoint endpoint;
        if (killSwitch_) {
            endpoint = parseEndpoint(request.config);
        }

        // Идентификатор сессии известен только после createSession,
        // поэтому события помечаются им через общую ячейку.
        auto sessionIdCell = std::make_shared<std::string>();
        // Сессии, остановленные по команде пользователя: их нельзя
        // считать потерей туннеля (блокировка в этом случае не нужна).
        auto stopFlag = std::make_shared<std::atomic<bool>>(false);

        const auto id = manager_.createSession(
            request.profileId, request.config,
            [redactor = redactor_, audit = audit_, sessionIdCell, killSwitch = killSwitch_,
             stopFlag,
             peerUid = request.peerUid](const zae::core::SessionEvent& event) {
                const auto& currentId = *sessionIdCell;
                switch (event.kind) {
                case zae::core::SessionEvent::Kind::StateChanged:
                    std::cout << '[' << currentId << " состояние] "
                              << static_cast<int>(event.state) << '\n';
                    // Итог подключения попадает в аудит-журнал: без
                    // секретов, но с указанием результата.
                    if (event.state == zae::core::SessionState::Connected) {
                        audit->record("connect-result", "success", "сессия=" + currentId, peerUid);
                        // Туннель работает: блокировка снимается.
                        if (killSwitch) {
                            killSwitch->setTunnelHealth(zae::core::safety::TunnelHealth::Up,
                                                       "туннель работает");
                        }
                    } else if (event.state == zae::core::SessionState::Error) {
                        audit->record("connect-result", "failed", "сессия=" + currentId, peerUid);
                        // Соединение разорвано: включается блокировка
                        // трафика, чтобы он не ушёл в открытую сеть.
                        if (killSwitch && !stopFlag->load()) {
                            killSwitch->setTunnelHealth(zae::core::safety::TunnelHealth::Lost,
                                                       "соединение разорвано");
                        }
                    } else if (event.state == zae::core::SessionState::Disconnected) {
                        if (killSwitch && !stopFlag->load()) {
                            killSwitch->setTunnelHealth(zae::core::safety::TunnelHealth::Lost,
                                                       "туннель отключился");
                        }
                    }
                    break;
                case zae::core::SessionEvent::Kind::AuthRequired:
                    std::cout << '[' << currentId << " учётные данные] требуется ввод\n";
                    break;
                case zae::core::SessionEvent::Kind::Error:
                    std::cout << '[' << currentId << " ошибка] "
                              << redact(redactor, event.message) << '\n';
                    break;
                case zae::core::SessionEvent::Kind::Log:
                    std::cout << '[' << currentId << " журнал] " << redact(redactor, event.message)
                              << '\n';
                    break;
                case zae::core::SessionEvent::Kind::Stats:
                    break;
                }
                std::cout.flush();
            },
            std::move(options));

        if (id.empty()) {
            reason = "Не удалось создать сессию";
            return false;
        }

        *sessionIdCell = id;

        {
            std::lock_guard<std::mutex> lock(mutex_);
            profileIds_[id] = request.profileId;
            stopFlags_[id] = stopFlag;
        }

        // Защита включается для созданной сессии: адрес сервера известен,
        // а идентификатор сессии нужен для журнала и восстановления
        // состояния после аварии.
        if (killSwitch_) {
            killSwitch_->arm(id, resolveHost(endpoint.host), endpoint.port);
        }

        sessionId = id;

        // Учётные данные передаются сразу: если сервер уже запросил ввод,
        // он будет обработан при первом обращении.
        auto session = manager_.session(id);
        if (session) {
            if (!request.username.empty()) {
                session->provideCredentials(request.username, request.password);
            }
            if (!request.challengeResponse.empty()) {
                session->provideChallengeResponse(request.challengeResponse);
            }
        }

        return true;
    }

    bool stopSession(const std::string& sessionId, std::string& reason) override {
        // Отметка о намеренной остановке: событие отключения не должно
        // восприниматься как потеря туннеля.
        {
            std::lock_guard<std::mutex> lock(mutex_);
            const auto it = stopFlags_.find(sessionId);
            if (it != stopFlags_.end() && it->second) {
                it->second->store(true);
            }
        }

        if (!manager_.session(sessionId)) {
            // Сессии нет, но блокировка могла остаться после аварии:
            // пользователь отключился, значит, блокировку нужно снять.
            if (killSwitch_ && killSwitch_->blocked()) {
                killSwitch_->reset("отключение по команде пользователя");
                reason = "Сессия не найдена: " + sessionId;
                return true;
            }
            reason = "Сессия не найдена: " + sessionId;
            return false;
        }

        manager_.stopSession(sessionId);

        {
            std::lock_guard<std::mutex> lock(mutex_);
            profileIds_.erase(sessionId);
            stopFlags_.erase(sessionId);
        }

        // Пользователь отключился: блокировка не нужна.
        if (killSwitch_) {
            killSwitch_->reset("отключение по команде пользователя");
        }
        return true;
    }

  private:
    static std::string redact(const std::shared_ptr<zae::ipc::SecretRedactor>& redactor,
                              const std::string& text) {
        if (!redactor) {
            return text;
        }
        return redactor->redact(text);
    }

    std::string profileIdOf(const std::string& sessionId) const {
        std::lock_guard<std::mutex> lock(mutex_);
        const auto it = profileIds_.find(sessionId);
        return it == profileIds_.end() ? std::string() : it->second;
    }

    zae::core::SessionManager& manager_;
    std::shared_ptr<zae::ipc::SecretRedactor> redactor_;
    std::shared_ptr<zae::ipc::AuditLog> audit_;
    std::shared_ptr<zae::core::macpf::KillSwitch> killSwitch_;
    mutable std::mutex mutex_;
    std::map<std::string, std::string> profileIds_;
    std::map<std::string, std::shared_ptr<std::atomic<bool>>> stopFlags_;
};

} // namespace

int runIpcService(int argc, char** argv) {
    zae::ipc::ServerConfig config;
    std::optional<uid_t> allowedUid;

    for (int i = 1; i < argc; ++i) {
        const std::string argument = argv[i];

        auto nextValue = [&](std::string& target) {
            if (i + 1 < argc) {
                target = argv[++i];
                return true;
            }
            return false;
        };

        if (argument == "--socket") {
            std::string value;
            if (!nextValue(value)) {
                std::cerr << "Укажите путь к сокету\n";
                return 1;
            }
            config.socketPath = value;
        } else if (argument == "--log") {
            std::string value;
            if (!nextValue(value)) {
                std::cerr << "Укажите путь к журналу\n";
                return 1;
            }
            config.logPath = value;
        } else if (argument == "--audit") {
            std::string value;
            if (!nextValue(value)) {
                std::cerr << "Укажите путь к аудит-журналу\n";
                return 1;
            }
            config.auditPath = value;
        } else if (argument == "--allowed-uid") {
            std::string value;
            if (!nextValue(value)) {
                std::cerr << "Укажите идентификатор пользователя\n";
                return 1;
            }
            try {
                allowedUid = static_cast<uid_t>(std::stoul(value));
            } catch (const std::exception&) {
                std::cerr << "Не удалось разобрать идентификатор пользователя: " << value << '\n';
                return 1;
            }
        } else if (argument == "--handshake-timeout") {
            std::string value;
            if (!nextValue(value)) {
                std::cerr << "Укажите таймаут рукопожатия в миллисекундах\n";
                return 1;
            }
            try {
                config.handshakeTimeoutMs = std::stoi(value);
            } catch (const std::exception&) {
                std::cerr << "Не удалось разобрать таймаут рукопожатия: " << value << '\n';
                return 1;
            }
        } else if (argument == "--serve" || argument == "--daemon") {
            // Режим службы: параметры разбираются и выше.
            continue;
        } else {
            std::cerr << "Неизвестный параметр: " << argument << '\n';
            return 1;
        }
    }

    config.allowedUid = resolveAllowedUid(allowedUid);

    auto redactor = std::make_shared<zae::ipc::SecretRedactor>();
    config.redactor = redactor;

    auto audit = std::make_shared<zae::ipc::AuditLog>(config.auditPath);
    audit->setRedactor(redactor);
    config.audit = audit;

    // Перед стартом возвращаем системный DNS к исходному состоянию:
    // прошлый процесс мог быть завершён аварийно.
    if (zae::core::macdns::restoreFromStateFile()) {
        std::cout << "zae-helper: настройки DNS восстановлены после аварийного завершения\n";
        std::cout.flush();
    }

    // Kill switch: правила pf применяются от root, поэтому помощник должен
    // работать с правами root. Если механизм pf недоступен, защита не
    // работает — это записывается в журнал, чтобы состояние было видно.
    auto killSwitch = std::make_shared<zae::core::macpf::KillSwitch>(
        std::make_shared<zae::core::macpf::PfctlBackend>());

    std::string pfError;
    if (!killSwitch->apply(&pfError)) {
        std::cout << "zae-helper: механизм pf недоступен, kill switch не работает: " << pfError
                  << '\n';
        std::cout.flush();
    }

    // Состояние kill switch после аварийного завершения: блокировка
    // восстанавливается, если пользователь не отключался.
    std::string killSwitchError;
    if (killSwitch->restoreFromStateFile(&killSwitchError)) {
        std::cout << "zae-helper: состояние kill switch восстановлено"
                  << (killSwitch->blocked() ? ": трафик остаётся заблокированным" : "") << '\n';
        if (!killSwitchError.empty()) {
            std::cout << "zae-helper: " << killSwitchError << '\n';
        }
        std::cout.flush();
    }

    zae::core::SessionManager manager;
    auto provider = std::make_shared<SessionManagerProvider>(manager, redactor, audit, killSwitch);

    zae::ipc::IpcServer server(config, provider);

    std::string error;
    if (!server.start(error)) {
        std::cerr << "Не удалось запустить IPC-сервер: " << error << '\n';
        return 1;
    }

    std::signal(SIGINT, handleServiceSignal);
    std::signal(SIGTERM, handleServiceSignal);

    std::cout << "zae-helper: IPC-сервер слушает " << config.socketPath << '\n';
    std::cout.flush();

    while (!g_serviceInterrupted.load()) {
        std::this_thread::sleep_for(std::chrono::milliseconds(200));
    }

    server.stop();

    // Служба остановлена: сетевое состояние возвращается к исходному.
    // Иначе после снятия помощника система осталась бы с DNS от
    // туннеля, которого уже нет, и запросы имени перестали бы
    // разрешаться.
    if (zae::core::macdns::restoreFromStateFile()) {
        std::cout << "zae-helper: настройки DNS восстановлены при остановке\n";
        std::cout.flush();
    }

    // Правила kill switch снимаются: служба остановлена штатно, туннеля
    // нет, блокировка трафика больше не нужна.
    killSwitch->reset("помощник остановлен");

    return 0;
}

} // namespace zae::helper
