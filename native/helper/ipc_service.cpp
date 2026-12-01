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
#include <string>
#include <thread>

#include <unistd.h>

#include "zae/core/mac_dns.hpp"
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

/// Адаптер менеджера сессий для IPC-обработчика.
///
/// IPC-слой работает с абстракцией SessionProvider и не знает о
/// zae::core::SessionManager: так менеджер сессий можно менять
/// независимо от протокола.
class SessionManagerProvider : public zae::ipc::SessionProvider {
  public:
    SessionManagerProvider(zae::core::SessionManager& manager,
                           std::shared_ptr<zae::ipc::SecretRedactor> redactor,
                           std::shared_ptr<zae::ipc::AuditLog> audit)
        : manager_(manager), redactor_(std::move(redactor)), audit_(std::move(audit)) {}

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
        options.tun = std::make_shared<zae::core::MacTunAdapter>();

        // Идентификатор сессии известен только после createSession,
        // поэтому события помечаются им через общую ячейку.
        auto sessionIdCell = std::make_shared<std::string>();

        const auto id = manager_.createSession(
            request.profileId, request.config,
            [redactor = redactor_, audit = audit_, sessionIdCell,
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
                    } else if (event.state == zae::core::SessionState::Error) {
                        audit->record("connect-result", "failed", "сессия=" + currentId, peerUid);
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
        if (!manager_.session(sessionId)) {
            reason = "Сессия не найдена: " + sessionId;
            return false;
        }

        manager_.stopSession(sessionId);

        {
            std::lock_guard<std::mutex> lock(mutex_);
            profileIds_.erase(sessionId);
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
    mutable std::mutex mutex_;
    std::map<std::string, std::string> profileIds_;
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

    zae::core::SessionManager manager;
    auto provider = std::make_shared<SessionManagerProvider>(manager, redactor, audit);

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

    return 0;
}

} // namespace zae::helper
