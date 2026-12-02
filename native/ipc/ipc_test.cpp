// Проверочные сценарии защищённого IPC-протокола версии 1.
//
// Сценарии не требуют прав root: сокет и журналы создаются во
// временном каталоге. Проверяются:
//   * несовместимость версий протокола;
//   * превышение предельного размера кадра;
//   * превышение предела частоты подключений;
//   * отклонение запрещённой директивы конфигурации;
//   * отсутствие секретов в журнале и аудит-журнале;
//   * получение списка сессий и обработка недоступности сокета.

#include <cstdlib>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

#include <unistd.h>

#include "zae/ipc/client.hpp"
#include "zae/ipc/frame.hpp"
#include "zae/ipc/server.hpp"
#include "zae/ipc/transport.hpp"

namespace {

int failures = 0;

void check(bool condition, const std::string& what) {
    if (condition) {
        std::cout << "  OK   " << what << std::endl;
    } else {
        std::cout << "  FAIL " << what << std::endl;
        ++failures;
    }
}

/// Временный каталог для сокета и журналов.
class TempDir {
  public:
    TempDir() {
        char pattern[] = "/tmp/zae-ipc-XXXXXX";
        const auto* created = ::mkdtemp(pattern);
        if (created != nullptr) {
            path_ = created;
        }
    }

    ~TempDir() {
        if (!path_.empty()) {
            std::error_code error;
            std::filesystem::remove_all(path_, error);
        }
    }

    const std::string& path() const { return path_; }

    std::string file(const std::string& name) const { return path_ + "/" + name; }

  private:
    std::string path_;
};

/// Читает файл целиком.
std::string readFile(const std::string& path) {
    std::ifstream file(path);
    if (!file) {
        return {};
    }
    std::ostringstream buffer;
    buffer << file.rdbuf();
    return buffer.str();
}

/// Менеджер сессий для проверок.
///
/// Настоящий помощник поднимает VPN-сессии, но проверки протокола не
/// должны зависеть от сети: этот менеджер только запоминает вызовы и
/// выдаёт идентификаторы сессий.
class FakeSessionProvider : public zae::ipc::SessionProvider {
  public:
    std::vector<zae::ipc::SessionInfo> listSessions() override { return sessions; }

    bool startSession(const zae::ipc::ConnectRequest& request, std::string& sessionId,
                      std::string& reason) override {
        ++startCalls;
        lastPassword = request.password;
        lastChallenge = request.challengeResponse;

        if (rejectConnect) {
            reason = "подключение отклонено по требованию проверки";
            return false;
        }

        zae::ipc::SessionInfo info;
        info.id = "session-" + std::to_string(++counter);
        info.profileId = request.profileId;
        info.state = zae::ipc::SessionStateKind::Connecting;
        info.bytesIn = 1024;
        info.bytesOut = 2048;
        sessions.push_back(info);
        sessionId = info.id;
        return true;
    }

    bool stopSession(const std::string& sessionId, std::string& reason) override {
        ++stopCalls;
        for (auto it = sessions.begin(); it != sessions.end(); ++it) {
            if (it->id == sessionId) {
                sessions.erase(it);
                return true;
            }
        }
        reason = "сессия не найдена: " + sessionId;
        return false;
    }

    int startCalls = 0;
    int stopCalls = 0;
    int counter = 0;
    bool rejectConnect = false;
    std::string lastPassword;
    std::string lastChallenge;
    std::vector<zae::ipc::SessionInfo> sessions;
};

/// Настройки сервера для проверок.
zae::ipc::ServerConfig testConfig(const TempDir& directory) {
    zae::ipc::ServerConfig config;
    config.socketPath = directory.file("helper.sock");
    config.logPath = directory.file("helper.log");
    config.auditPath = directory.file("audit.log");
    config.handshakeTimeoutMs = 2000;
    config.commandTimeoutMs = 2000;
    config.maxConnectionsPerWindow = 3;
    config.connectionWindowMs = 60000;
    return config;
}

/// Конфигурация с встроенными сертификатами и ключами.
std::string validConfig() {
    return "client\n"
           "dev tun\n"
           "proto udp\n"
           "remote vpn.example.com 1194\n"
           "nobind\n"
           "persist-key\n"
           "persist-tun\n"
           "remote-cert-tls server\n"
           "<ca>\n"
           "СЕРТИФИКАТ\n"
           "</ca>\n"
           "<cert>\n"
           "СЕРТИФИКАТ\n"
           "</cert>\n"
           "<key>\n"
           "PRIVATEKEYMATERIAL\n"
           "</key>\n";
}

// --- Сценарии ----------------------------------------------------------------

/// Несовпадение версий: клиент объявляет неподдерживаемую версию.
void testVersionMismatch() {
    std::cout << "Сценарий: несовпадение версий протокола" << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();
    zae::ipc::IpcServer server(testConfig(directory), provider);

    std::string error;
    check(server.start(error), "сервер запущен");

    zae::ipc::IpcClientConfig clientConfig;
    clientConfig.socketPath = directory.file("helper.sock");
    clientConfig.protocolVersion = 2; // версия, которую помощник не понимает

    zae::ipc::IpcClient client(clientConfig);
    zae::ipc::IpcError result;
    const bool connected = client.connect(result);

    check(!connected, "соединение с несовпадающей версией отклонено");
    check(result.isVersionMismatch(), "возвращён код несовместимости версий");
    check(result.message.find("верс") != std::string::npos,
          "сообщение содержит упоминание версии: " + result.message);
    check(client.versionMismatch(), "клиент пометил несовместимость версий");
    check(!client.connected(), "соединение закрыто");

    const auto audit = readFile(directory.file("audit.log"));
    check(audit.find("ipc-handshake") != std::string::npos,
          "в аудит-журнале зафиксирован отказ по версии");

    server.stop();
}

/// Превышение предельного размера кадра: соединение закрывается,
/// состояние системы не меняется.
void testOversizedFrame() {
    std::cout << "Сценарий: превышение предельного размера кадра" << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();
    zae::ipc::IpcServer server(testConfig(directory), provider);

    std::string error;
    check(server.start(error), "сервер запущен");

    int fd = -1;
    check(zae::ipc::connectUnixSocket(directory.file("helper.sock"), fd, error),
          "сокет подключён");

    zae::ipc::FrameTransport transport(fd);

    zae::ipc::Frame hello;
    hello.type = zae::ipc::FrameType::Hello;
    hello.sequence = 1;
    zae::ipc::setString(hello, zae::ipc::FieldId::ClientName, "test");
    check(transport.writeFrame(hello, error), "рукопожатие отправлено");

    zae::ipc::Frame frame;
    zae::ipc::ErrorCode code = zae::ipc::ErrorCode::None;
    const auto status = transport.readFrame(frame, 2000, code, error);
    check(status == zae::ipc::ReadStatus::Ok && frame.type == zae::ipc::FrameType::HelloAck,
          "подтверждение рукопожатия получено");

    const auto commandsBefore = server.handledCommands();

    // Кадр больше предельного размера: тело не читается, соединение
    // закрывается, состояние не меняется.
    //
    // Отправляется только заголовок с завышенной длиной: так проверяется
    // именно отказ по объявленному размеру, а не передача тела.
    std::vector<std::uint8_t> header(zae::ipc::kFrameHeaderSize);
    auto putUint32 = [](std::vector<std::uint8_t>& buffer, std::size_t offset,
                         std::uint32_t value) {
        buffer[offset] = static_cast<std::uint8_t>((value >> 24) & 0xFFu);
        buffer[offset + 1] = static_cast<std::uint8_t>((value >> 16) & 0xFFu);
        buffer[offset + 2] = static_cast<std::uint8_t>((value >> 8) & 0xFFu);
        buffer[offset + 3] = static_cast<std::uint8_t>(value & 0xFFu);
    };
    putUint32(header, 0, zae::ipc::kFrameMagic);
    header[4] = 0;
    header[5] = zae::ipc::kProtocolVersion;
    header[6] = 0;
    header[7] = static_cast<std::uint8_t>(zae::ipc::FrameType::Request);
    putUint32(header, 8, static_cast<std::uint32_t>(zae::ipc::kMaxFrameBodySize + 1));
    putUint32(header, 12, 2);

    const auto written = ::write(fd, header.data(), header.size());
    check(written == static_cast<ssize_t>(header.size()), "заголовок большого кадра отправлен");

    zae::ipc::Frame answer;
    const auto answerStatus = transport.readFrame(answer, 2000, code, error);
    check(answerStatus == zae::ipc::ReadStatus::Ok && answer.type == zae::ipc::FrameType::Error,
          "помощник сообщил об ошибке");
    check(code == zae::ipc::ErrorCode::None ||
              zae::ipc::getUint32(answer, zae::ipc::FieldId::ErrorCode, 0) ==
                  static_cast<std::uint32_t>(zae::ipc::ErrorCode::MessageTooLarge),
          "код ошибки: превышен размер сообщения");

    const auto answerCode = zae::ipc::getUint32(answer, zae::ipc::FieldId::ErrorCode, 0);
    check(answerCode == static_cast<std::uint32_t>(zae::ipc::ErrorCode::MessageTooLarge),
          "помощник вернул код message-too-large");

    // Соединение закрыто: следующее чтение не даёт данных.
    const auto closedStatus = transport.readFrame(answer, 2000, code, error);
    check(closedStatus == zae::ipc::ReadStatus::Closed, "соединение закрыто");

    check(provider->startCalls == 0, "подключение не начиналось");
    check(server.handledCommands() == commandsBefore, "состояние системы не изменилось");

    server.stop();
}

/// Превышение предела частоты подключений.
/// Предел частоты по умолчанию не должен мешать обычному клиенту.
///
/// Клиент опрашивает состояние сессии, поэтому за минуту он успевает
/// обратиться к помощнику много раз: подключение, список сессий, состояние
/// и проверка связи. Прежний предел в пять подключений на минуту отвергал
/// такой запрос — клиент терял доступ к собственному туннелю.
void testDefaultRateLimitAllowsClientBurst() {
    std::cout << "Сценарий: обычный клиент не упирается в предел частоты" << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();

    zae::ipc::ServerConfig config;
    config.socketPath = directory.file("helper.sock");
    config.logPath = directory.file("helper.log");
    config.auditPath = directory.file("audit.log");
    config.handshakeTimeoutMs = 2000;
    config.commandTimeoutMs = 2000;

    zae::ipc::IpcServer server(config, provider);

    std::string error;
    check(server.start(error), "сервер запущен с настройками по умолчанию");

    zae::ipc::IpcClientConfig clientConfig;
    clientConfig.socketPath = directory.file("helper.sock");

    const int burst = 12;
    int accepted = 0;
    std::string lastError;
    for (int i = 0; i < burst; ++i) {
        zae::ipc::IpcClient client(clientConfig);
        zae::ipc::IpcError result;
        if (client.connect(result)) {
            ++accepted;
        } else {
            // Причина отказа нужна в выводе теста: без неё падение
            // выглядит как «помощник не отвечает» и его невозможно
            // диагностировать по журналу сборки.
            lastError = result.message;
        }
    }

    check(accepted == burst,
          "серия из " + std::to_string(burst) + " подключений принята, принято: " +
              std::to_string(accepted) +
              ", отклонено сервером: " + std::to_string(server.rejectedConnections()) +
              (lastError.empty() ? "" : ", последняя ошибка: " + lastError));

    server.stop();

    if (accepted != burst) {
        // Журналы помощника объясняют причину отказа: без них падение
        // невозможно разобрать по выводу теста.
        const auto log = readFile(directory.file("helper.log"));
        const auto audit = readFile(directory.file("audit.log"));
        std::cout << "  ЖУРНАЛ ПОМОЩНИКА:\n" << log << std::endl;
        std::cout << "  ЖУРНАЛ АУДИТА:\n" << audit << std::endl;
    }
}

void testRateLimit() {
    std::cout << "Сценарий: превышение предела частоты подключений" << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();

    auto config = testConfig(directory);
    config.maxConnectionsPerWindow = 2;

    zae::ipc::IpcServer server(config, provider);

    std::string error;
    check(server.start(error), "сервер запущен");

    zae::ipc::IpcClientConfig clientConfig;
    clientConfig.socketPath = directory.file("helper.sock");

    zae::ipc::IpcClient first(clientConfig);
    zae::ipc::IpcClient second(clientConfig);
    zae::ipc::IpcError result;

    check(first.connect(result), "первое подключение принято");
    check(second.connect(result), "второе подключение принято");

    zae::ipc::IpcClient third(clientConfig);
    const bool connected = third.connect(result);
    check(!connected, "третье подключение отклонено");
    check(result.code == zae::ipc::ErrorCode::RateLimited, "возвращён код rate-limited");
    check(result.message.find("частот") != std::string::npos,
          "сообщение объясняет причину: " + result.message);

    // Ранее установленные соединения продолжают работать.
    std::vector<zae::ipc::SessionInfo> sessions;
    check(first.listSessions(sessions, result), "первое соединение работает");
    check(second.listSessions(sessions, result), "второе соединение работает");
    check(server.rejectedConnections() == 1, "отклонено одно подключение");

    server.stop();

    // Предел числа команд в секунду на одном соединении.
    TempDir commandDirectory;
    auto commandProvider = std::make_shared<FakeSessionProvider>();

    auto commandConfig = testConfig(commandDirectory);
    commandConfig.maxConnectionsPerWindow = 10;
    commandConfig.maxCommandsPerSecond = 3;

    zae::ipc::IpcServer commandServer(commandConfig, commandProvider);
    check(commandServer.start(error), "сервер с лимитом команд запущен");

    zae::ipc::IpcClientConfig commandClientConfig;
    commandClientConfig.socketPath = commandDirectory.file("helper.sock");

    zae::ipc::IpcClient commandClient(commandClientConfig);
    check(commandClient.connect(result), "подключение выполнено");

    int accepted = 0;
    int rejected = 0;
    for (int i = 0; i < 5; ++i) {
        zae::ipc::IpcError commandError;
        if (commandClient.ping(commandError)) {
            ++accepted;
        } else {
            ++rejected;
            check(commandError.code == zae::ipc::ErrorCode::RateLimited,
                  "превышение лимита команд: код rate-limited");
        }
    }
    check(accepted == 3, "принято ровно 3 команды из 5 (лимит за секунду)");
    check(rejected == 2, "оставшиеся команды отклонены");
    check(commandClient.connected(), "соединение осталось открытым");

    commandServer.stop();
}

/// Отклонение запрещённой директивы конфигурации.
void testForbiddenDirective() {
    std::cout << "Сценарий: отклонение запрещённой директивы конфигурации" << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();
    zae::ipc::IpcServer server(testConfig(directory), provider);

    std::string error;
    check(server.start(error), "сервер запущен");

    zae::ipc::IpcClientConfig clientConfig;
    clientConfig.socketPath = directory.file("helper.sock");

    zae::ipc::IpcClient client(clientConfig);
    zae::ipc::IpcError result;
    check(client.connect(result), "рукопожатие выполнено");

    // Запуск внешней программы.
    zae::ipc::ConnectRequest request;
    request.profileId = "work";
    request.config = "client\ndev tun\nremote vpn.example.com 1194\nup /tmp/script.sh\n";

    std::string sessionId;
    const bool connected = client.connectSession(request, sessionId, result);
    check(!connected, "подключение отклонено");
    check(result.code == zae::ipc::ErrorCode::ConfigRejected, "код: config-rejected");
    check(result.message.find("up") != std::string::npos,
          "сообщение содержит имя запрещённой директивы: " + result.message);
    check(provider->startCalls == 0, "подключение не начиналось");

    // Подключение плагина.
    request.config = "client\ndev tun\nplugin /tmp/plugin.so\n";
    check(!client.connectSession(request, sessionId, result), "плагин отклонён");
    check(result.message.find("plugin") != std::string::npos,
          "указана директива plugin: " + result.message);

    // Ссылка на внешний файл.
    request.config = "client\ndev tun\nca /etc/ssl/certs/ca-certificates.crt\n";
    check(!client.connectSession(request, sessionId, result), "внешний файл отклонён");
    check(result.message.find("ca") != std::string::npos,
          "указана директива ca: " + result.message);
    check(result.message.find("встроить") != std::string::npos,
          "сообщение требует встроить содержимое: " + result.message);

    // Директива вне allowlist.
    request.config = "client\ndev tun\nsome-unknown-directive value\n";
    check(!client.connectSession(request, sessionId, result), "неизвестная директива отклонена");
    check(result.message.find("some-unknown-directive") != std::string::npos,
          "указана неизвестная директива: " + result.message);
    check(provider->startCalls == 0, "подключение не начиналось");

    // Разрешённая конфигурация принимается.
    request.config = validConfig();
    check(client.connectSession(request, sessionId, result), "разрешённая конфигурация принята");
    check(provider->startCalls == 1, "подключение выполнено");

    server.stop();
}

/// Отсутствие секретов в журнале и аудит-журнале.
void testSecretsRedaction() {
    std::cout << "Сценарий: отсутствие секретов в журнале и аудит-журнале" << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();
    zae::ipc::IpcServer server(testConfig(directory), provider);

    std::string error;
    check(server.start(error), "сервер запущен");

    zae::ipc::IpcClientConfig clientConfig;
    clientConfig.socketPath = directory.file("helper.sock");

    zae::ipc::IpcClient client(clientConfig);
    zae::ipc::IpcError result;
    check(client.connect(result), "рукопожатие выполнено");

    const std::string password = "S3cret-Passw0rd";
    const std::string challenge = "654321";

    zae::ipc::ConnectRequest request;
    request.profileId = "work";
    request.config = validConfig();
    request.username = "user";
    request.password = password;
    request.challengeResponse = challenge;

    std::string sessionId;
    check(client.connectSession(request, sessionId, result), "подключение принято");
    check(provider->lastPassword == password, "пароль передан менеджеру сессий");

    // Журнал намеренно получает строку с секретом: редакция обязана
    // заменить его на заглушку.
    server.logger().warn("учётные данные: " + password + ", код: " + challenge);

    const auto log = readFile(directory.file("helper.log"));
    const auto audit = readFile(directory.file("audit.log"));

    check(log.find(password) == std::string::npos, "в журнале нет пароля");
    check(log.find(challenge) == std::string::npos, "в журнале нет одноразового кода");
    check(log.find("PRIVATEKEYMATERIAL") == std::string::npos, "в журнале нет приватного ключа");
    check(log.find("REDACTED") != std::string::npos, "секрет в журнале заменён заглушкой");

    check(audit.find(password) == std::string::npos, "в аудит-журнале нет пароля");
    check(audit.find(challenge) == std::string::npos, "в аудит-журнале нет одноразового кода");
    check(audit.find("PRIVATEKEYMATERIAL") == std::string::npos,
          "в аудит-журнале нет приватного ключа");
    check(audit.find("op=connect") != std::string::npos, "в аудит-журнале есть запись о подключении");
    check(audit.find("result=success") != std::string::npos, "зафиксирован результат подключения");

    server.stop();
}

/// Клиент: список сессий и недоступность сокета.
void testClientSessions() {
    std::cout << "Сценарий: клиент получает список сессий и обрабатывает недоступность сокета"
              << std::endl;

    TempDir directory;
    auto provider = std::make_shared<FakeSessionProvider>();

    provider->sessions.push_back({"session-1", "work", zae::ipc::SessionStateKind::Connected, 10,
                                   20});
    provider->sessions.push_back({"session-2", "home", zae::ipc::SessionStateKind::Connecting, 0,
                                   0});

    // Сведения о туннеле: клиент должен получать их, чтобы отличать
    // туннель ZAE от других туннелей на той же машине.
    provider->sessions[0].tunnel.interfaceName = "utun4";
    provider->sessions[0].tunnel.dnsState = "conflict";
    provider->sessions[0].tunnel.dnsServers = {"10.8.0.1", "10.8.0.2"};
    provider->sessions[0].tunnel.addresses = {"10.8.0.6/24"};
    provider->sessions[0].tunnel.routes = {"10.8.0.0/24"};
    provider->sessions[0].tunnel.mtu = 1500;

    zae::ipc::IpcServer server(testConfig(directory), provider);

    std::string error;
    check(server.start(error), "сервер запущен");

    zae::ipc::IpcClientConfig clientConfig;
    clientConfig.socketPath = directory.file("helper.sock");

    zae::ipc::IpcClient client(clientConfig);
    zae::ipc::IpcError result;
    check(client.connect(result), "клиент подключился");
    check(client.serverVersion() == zae::ipc::kProtocolVersion, "версия протокола совпала");

    std::vector<zae::ipc::SessionInfo> sessions;
    check(client.listSessions(sessions, result), "список сессий получен");
    check(sessions.size() == 2, "в списке две сессии");
    if (sessions.size() == 2) {
        check(sessions[0].id == "session-1" && sessions[0].profileId == "work",
              "первая сессия описана верно");
        check(sessions[0].state == zae::ipc::SessionStateKind::Connected, "состояние сессии верно");
        check(sessions[0].bytesIn == 10 && sessions[0].bytesOut == 20, "счётчики сессии верны");
        check(sessions[0].tunnel.interfaceName == "utun4", "имя интерфейса туннеля передано");
        check(sessions[0].tunnel.dnsState == "conflict", "состояние системного DNS передано");
        check(sessions[0].tunnel.dnsServers.size() == 2 &&
                  sessions[0].tunnel.dnsServers[0] == "10.8.0.1",
              "адреса DNS туннеля переданы");
        check(sessions[0].tunnel.addresses.size() == 1 &&
                  sessions[0].tunnel.addresses[0] == "10.8.0.6/24",
              "адреса туннеля переданы");
        check(sessions[0].tunnel.routes.size() == 1 &&
                  sessions[0].tunnel.routes[0] == "10.8.0.0/24",
              "маршруты туннеля переданы");
        check(sessions[0].tunnel.mtu == 1500, "MTU туннеля передан");
    }

    zae::ipc::SessionInfo state;
    check(client.sessionState("session-2", state, result), "состояние сессии получено");
    check(state.state == zae::ipc::SessionStateKind::Connecting, "состояние второй сессии верно");

    check(client.ping(result), "проверка живости соединения выполнена");

    // Помощник остановлен: сокет недоступен.
    server.stop();

    std::vector<zae::ipc::SessionInfo> empty;
    const bool listed = client.listSessions(empty, result);
    check(!listed, "после остановки помощника запрос не выполняется");
    check(result.code == zae::ipc::ErrorCode::SocketUnavailable,
          "возвращён код socket-unavailable");

    zae::ipc::IpcError reconnectError;
    check(!client.reconnect(reconnectError), "переподключение к остановленному помощнику не удалось");
    check(reconnectError.code == zae::ipc::ErrorCode::SocketUnavailable,
          "переподключение сообщает о недоступности сокета");

    // Сокет, которого нет, — тоже штатная ситуация.
    zae::ipc::IpcClientConfig missingConfig;
    missingConfig.socketPath = directory.file("missing.sock");
    zae::ipc::IpcClient missing(missingConfig);
    zae::ipc::IpcError missingError;
    check(!missing.connect(missingError), "подключение к отсутствующему сокету не удалось");
    check(missingError.code == zae::ipc::ErrorCode::SocketUnavailable,
          "код: socket-unavailable");
}

struct Scenario {
    const char* name;
    void (*run)();
};

} // namespace

/// Проверка идентификатора подключившегося процесса.
///
/// Помощник работает от root, поэтому каждому подключению нужно убедиться,
/// что за ним стоит разрешённый пользователь: иначе любой локальный
/// пользователь получил бы возможность менять маршруты и DNS системы.
void testPeerUidCheck() {
    std::cout << "Сценарий: проверка идентификатора подключившегося" << std::endl;

    const uid_t currentUid = ::getuid();

    // 1. Разрешён текущий пользователь: подключение принимается.
    {
        TempDir directory;
        auto provider = std::make_shared<FakeSessionProvider>();
        auto config = testConfig(directory);
        config.allowedUid = currentUid;
        config.socketOwnerUid = currentUid;

        zae::ipc::IpcServer server(config, provider);
        std::string error;
        check(server.start(error), "сервер запущен с разрешённым пользователем");

        zae::ipc::IpcClientConfig clientConfig;
        clientConfig.socketPath = directory.file("helper.sock");

        zae::ipc::IpcClient client(clientConfig);
        zae::ipc::IpcError result;
        check(client.connect(result), "подключение разрешённого пользователя принято");

        std::vector<zae::ipc::SessionInfo> sessions;
        check(client.listSessions(sessions, result), "запрос списка сессий выполнен");

        server.stop();
    }

    // 2. Разрешён другой пользователь: подключение отклоняется.
    //
    // Владение сокетом остаётся за текущим пользователем: иначе отказ
    // был бы виден только как невозможность подключиться, и проверка
    // идентификатора в ответе протокола не наблюдалась бы.
    {
        TempDir directory;
        auto provider = std::make_shared<FakeSessionProvider>();
        auto config = testConfig(directory);
        config.allowedUid = currentUid + 1;
        config.socketOwnerUid = currentUid;

        zae::ipc::IpcServer server(config, provider);
        std::string error;
        check(server.start(error), "сервер запущен с чужим разрешённым пользователем");

        zae::ipc::IpcClientConfig clientConfig;
        clientConfig.socketPath = directory.file("helper.sock");

        zae::ipc::IpcClient client(clientConfig);
        zae::ipc::IpcError result;
        check(!client.connect(result), "подключение чужого пользователя отклонено");
        check(result.code == zae::ipc::ErrorCode::Unauthorized,
              "возвращён код отказа по авторизации");
        check(result.message.find("пользователь") != std::string::npos,
              "сообщение объясняет причину отказа: " + result.message);
        check(!client.connected(), "соединение закрыто");

        const auto audit = readFile(directory.file("audit.log"));
        check(audit.find("uid не имеет разрешения") != std::string::npos,
              "в аудит-журнале зафиксирован отказ по идентификатору пользователя");

        server.stop();
    }

    // 3. Ограничение не настроено: подключение принимается, но в журнал
    //    пишется предупреждение — такой режим небезопасен.
    {
        TempDir directory;
        auto provider = std::make_shared<FakeSessionProvider>();
        auto config = testConfig(directory);
        config.allowedUid.reset();
        config.socketOwnerUid = currentUid;

        zae::ipc::IpcServer server(config, provider);
        std::string error;
        check(server.start(error), "сервер запущен без ограничения по пользователю");

        const auto log = readFile(directory.file("helper.log"));
        check(log.find("Ограничение по UID не настроено") != std::string::npos,
              "в журнале есть предупреждение об отсутствии ограничения");

        server.stop();
    }
}

int main(int argc, char** argv) {
    const std::vector<Scenario> scenarios = {
        {"version-mismatch", testVersionMismatch},
        {"oversized-frame", testOversizedFrame},
        {"rate-limit", testRateLimit},
        {"client-burst", testDefaultRateLimitAllowsClientBurst},
        {"forbidden-directive", testForbiddenDirective},
        {"secrets-redaction", testSecretsRedaction},
        {"client-sessions", testClientSessions},
        {"peer-uid-check", testPeerUidCheck},
    };

    if (argc > 1) {
        const std::string requested = argv[1];
        for (const auto& scenario : scenarios) {
            if (requested == scenario.name) {
                scenario.run();
                std::cout << (failures == 0 ? "Сценарий пройден" : "Сценарий провален") << std::endl;
                return failures == 0 ? 0 : 1;
            }
        }
        std::cerr << "Неизвестный сценарий: " << requested << std::endl;
        return 2;
    }

    for (const auto& scenario : scenarios) {
        std::cout << "--- " << scenario.name << " ---" << std::endl;
        scenario.run();
    }

    std::cout << (failures == 0 ? "Все проверки пройдены" : "Есть неуспешные проверки") << std::endl;
    return failures == 0 ? 0 : 1;
}
