// Стресс-тест нативного слоя ZAE.
//
// Тест выполняет 100 циклов подключения и отключения и следит за двумя
// показателями процесса: числом открытых файловых дескрипторов и объёмом
// резидентной памяти (RSS). Оба показателя сравниваются с состоянием до
// первого цикла: утечка ресурсов проявила бы себя как устойчивый рост.
//
// Режимы работы:
//
//  * Сервер доступен — циклы идут к тестовому серверу OpenVPN. Профиль
//    сервера задаётся переменной окружения ZAE_STRESS_PROFILE (путь к
//    файлу .ovpn), учётные данные — ZAE_STRESS_USERNAME и ZAE_STRESS_PASSWORD.
//    Адрес сервера берётся из директивы `remote` профиля (или из
//    ZAE_STRESS_SERVER в виде "host:port").
//
//  * Сервер недоступен — тест НЕ падает. Сетевая часть пропускается с
//    явным сообщением, а циклы выполняются против локального TCP-сервера
//    на loopback: сервер принимает соединение и сразу закрывает его, поэтому
//    цикл проходит полный путь «подключение → обрыв транспорта →
//    отключение». Внешняя сеть и права root не требуются.
//
// Тест не требует root и не требует сети для базовой части.

#include "resource_probe.hpp"

#include "zae/core/session.hpp"

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#if !defined(_WIN32)
#include <arpa/inet.h>
#include <fcntl.h>
#include <netdb.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <unistd.h>
#endif

namespace {

using zae::core::Session;
using zae::core::SessionEvent;
using zae::core::SessionState;

// --- Параметры теста --------------------------------------------------------

/// Число циклов подключения и отключения по умолчанию.
constexpr int kDefaultCycleCount = 100;

/// Допустимое превышение числа открытых дескрипторов.
///
/// Обоснование: процесс может лениво открыть несколько служебных
/// дескрипторов (например, `/dev/urandom` или сокет резолвера), поэтому
/// несколько штук допускаются. Утечка одного дескриптора на цикл дала бы
/// +100 дескрипторов и была бы поймана с большим запасом.
constexpr int kMaxFdGrowth = 4;

/// Признак сборки с AddressSanitizer.
///
/// Санитайзер меняет аллокатор: освобождённая память уходит в карантин
/// (по умолчанию до 256 МиБ) и возвращается операционной системе не сразу.
/// Поэтому в санитайзерной сборке рост резидентной памяти линейный и не
/// является признаком утечки: утечки там ловит сам AddressSanitizer.
#if defined(__SANITIZE_ADDRESS__)
constexpr bool kAddressSanitizerEnabled = true;
#elif defined(__has_feature)
#if __has_feature(address_sanitizer)
constexpr bool kAddressSanitizerEnabled = true;
#else
constexpr bool kAddressSanitizerEnabled = false;
#endif
#else
constexpr bool kAddressSanitizerEnabled = false;
#endif

/// Допустимое превышение резидентной памяти в обычной сборке (16 МиБ).
///
/// Обоснование: первые же циклы поднимают ленивые аллокации (буферы ядра,
/// арена аллокатора), после чего рост прекращается. Утечка даже небольшого
/// объекта сессии на каждом из 100 циклов превысила бы этот порог.
constexpr std::uint64_t kMaxRssGrowthBytes = 16ULL * 1024 * 1024;

/// Допустимое превышение резидентной памяти в санитайзерной сборке (256 МиБ).
///
/// Обоснование: карантин AddressSanitizer удерживает освобождённые блоки
/// до 256 МиБ, поэтому при 100 циклах рост резидентной памяти на десятки
/// мегабайт — нормальное поведение санитайзера, а не утечка. Настоящие
/// утечки в такой сборке ловит сам AddressSanitizer (на Linux — ещё и
/// LeakSanitizer).
constexpr std::uint64_t kMaxRssGrowthBytesSanitized = 256ULL * 1024 * 1024;

/// Максимальное время ожидания завершения одного цикла.
constexpr std::chrono::seconds kCycleTimeout{30};

/// Пауза после установления соединения.
///
/// Даёт ядру время отработать установленное соединение: цикл проверяет
/// и отключение, а не только подключение.
constexpr std::chrono::milliseconds kConnectedHold{300};

/// Тело локального профиля для режима «сервер недоступен».
///
/// Директива `setenv CLIENT_CERT 0` отключает требование клиентского
/// сертификата: без неё ядро запрашивает сертификат через внешний PKI и
/// обрывает попытку ещё до установки транспортного соединения.
///
/// Встроенный корневой сертификат — тестовый, он нужен только для того,
/// чтобы ядро разобрало профиль: подключение всё равно обрывается на
/// транспортном уровне.
constexpr const char *kLocalProfileBody = R"(client
dev tun
proto tcp-client
nobind
persist-key
persist-tun
remote-cert-tls server
setenv CLIENT_CERT 0
verb 1
<ca>
-----BEGIN CERTIFICATE-----
MIIDHTCCAgWgAwIBAgIURniAv7GjWYkLi6TnWc9pzqulsdwwDQYJKoZIhvcNAQEL
BQAwHTEbMBkGA1UEAwwSWkFFIHN0cmVzcyB0ZXN0IENBMCAXDTI2MTIwMTA5MDYz
N1oYDzIxMjYxMTA3MDkwNjM3WjAdMRswGQYDVQQDDBJaQUUgc3RyZXNzIHRlc3Qg
Q0EwggEiMA0GCSqGSIb3DQEBAQUAA4IBDwAwggEKAoIBAQDOT8MDprEVTfnx1HE4
7s+M6ADyPJTogNVFwmntqjopiOfumDu1N9c98+DETXbXAOvsJfL5I6kEuf6djiKK
pSKbWvv6ZvQivcXJwMhfo1UCxC0RuqFU7eL04LncFwr0znHcn4CgA27WizhW7VCP
nOaI6IJJYuy7PvtRRcR7gcHLANnikc+Kdtpg7qBl1hd9CrLRgymq468iLiY3Qac+
cXxD0iF8NrhD2rOH4pIDeLiYFv3ClEQa34T75qecZtOEq5iU9xg4uPJ255zIsGLW
0B6JbrOzfkRp56XadmPp808eYSoNvG6mFUAfd2S2O6XhRCoJ7mbi61oML/YaQWGi
0U3pAgMBAAGjUzBRMB0GA1UdDgQWBBRZ6sMmlN0WQ1EaY8PRHDXmG30SPjAfBgNV
HSMEGDAWgBRZ6sMmlN0WQ1EaY8PRHDXmG30SPjAPBgNVHRMBAf8EBTADAQH/MA0G
CSqGSIb3DQEBCwUAA4IBAQDGpi5gNAahP4U3O7TWujQxcl/AUSLEMAu/G+Vxl9xW
1dv64EqTqXzlP1x5iujFs5QVg9VzOx5bseS1Hydp6Z8zg+4IWvTfWzh3qPOpx2GE
ltuArmVbS/G2kU/uwD7XSVPRlCDBpETxj5AqhyO9L40/AC7QWIBOXa2FwPuaiPUw
mSJUHMsZQBtQ3qqlMovOZd+RXTyPhJ+M95MFRyMND4KFxbgu15EwrlqnggJIHk65
aYYuD+tR/2mjXX3NuygYptRTKrMpjLGmwL/liO4QwCP5qw9bhMkyf77BgDE066s2
sYBqfTPBWgcNd45nb/6TzFPnrcDrVY3vaKOGArQw6pea
-----END CERTIFICATE-----
</ca>
)";

/// Читает переменную окружения; возвращает пустую строку, если переменной нет.
std::string environment(const char *name) {
    const char *value = std::getenv(name);
    return value != nullptr ? std::string(value) : std::string();
}

/// Читает положительное число из переменной окружения.
int environmentInt(const char *name, int fallback) {
    const auto raw = environment(name);
    if (raw.empty()) {
        return fallback;
    }
    try {
        const int value = std::stoi(raw);
        return value > 0 ? value : fallback;
    } catch (const std::exception &) {
        return fallback;
    }
}

/// Возвращает допустимое превышение резидентной памяти в байтах.
///
/// Значение по умолчанию зависит от того, собрана ли программа с
/// AddressSanitizer; при необходимости порог переопределяется переменной
/// окружения ZAE_STRESS_MAX_RSS_GROWTH (в байтах).
std::uint64_t maxRssGrowthBytes() {
    const auto override = environment("ZAE_STRESS_MAX_RSS_GROWTH");
    if (!override.empty()) {
        try {
            return static_cast<std::uint64_t>(std::stoull(override));
        } catch (const std::exception &) {
            // Некорректное значение игнорируется: используется порог
            // по умолчанию.
        }
    }

#if defined(__SANITIZE_ADDRESS__)
    return kMaxRssGrowthBytesSanitized;
#elif defined(__has_feature)
#if __has_feature(address_sanitizer)
    return kMaxRssGrowthBytesSanitized;
#else
    return kMaxRssGrowthBytes;
#endif
#else
    return kMaxRssGrowthBytes;
#endif
}

/// Признак подробного вывода событий сессии (для диагностики).
bool verboseEvents() {
    const auto value = environment("ZAE_STRESS_VERBOSE");
    return !value.empty() && value != "0";
}

/// Читает файл профиля. Возвращает false, если файл не читается.
bool readFile(const std::string &path, std::string &content) {
    std::ifstream stream(path);
    if (!stream) {
        return false;
    }
    std::ostringstream buffer;
    buffer << stream.rdbuf();
    content = buffer.str();
    return true;
}

/// Локальный TCP-сервер для базовой части теста.
///
/// Принимает соединение и сразу закрывает его. Благодаря этому базовая
/// часть проходит полный путь «подключение → обрыв транспорта →
/// отключение», не требуя внешней сети и прав root.
class LocalTcpServer {
  public:
    ~LocalTcpServer() { stop(); }

    LocalTcpServer() = default;
    LocalTcpServer(const LocalTcpServer &) = delete;
    LocalTcpServer &operator=(const LocalTcpServer &) = delete;

    /// Запускает сервер на свободном порту loopback.
    bool start() {
        listenFd_ = ::socket(AF_INET, SOCK_STREAM, 0);
        if (listenFd_ < 0) {
            return false;
        }

        int reuse = 1;
        ::setsockopt(listenFd_, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));

        sockaddr_in address{};
        address.sin_family = AF_INET;
        address.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        address.sin_port = 0; // порт выбирает система

        if (::bind(listenFd_, reinterpret_cast<sockaddr *>(&address), sizeof(address)) < 0 ||
            ::listen(listenFd_, 16) < 0) {
            ::close(listenFd_);
            listenFd_ = -1;
            return false;
        }

        socklen_t length = sizeof(address);
        if (::getsockname(listenFd_, reinterpret_cast<sockaddr *>(&address), &length) < 0) {
            ::close(listenFd_);
            listenFd_ = -1;
            return false;
        }
        port_ = ntohs(address.sin_port);

        running_.store(true);
        worker_ = std::thread([this] { serve(); });
        return true;
    }

    /// Порт, на котором слушает сервер.
    int port() const { return port_; }

    /// Число принятых соединений.
    ///
    /// Показывает, что циклы действительно устанавливали соединение, а не
    /// отваливались на этапе разбора профиля.
    int acceptedConnections() const { return accepted_.load(); }

    /// Останавливает сервер и освобождает дескриптор.
    void stop() {
        running_.store(false);
        if (worker_.joinable()) {
            worker_.join();
        }
        if (listenFd_ >= 0) {
            ::close(listenFd_);
            listenFd_ = -1;
        }
    }

  private:
    /// Принимает соединения и сразу закрывает их: клиент видит обрыв
    /// транспорта, а сервер не накапливает ресурсы.
    void serve() {
        while (running_.load()) {
            pollfd descriptor{};
            descriptor.fd = listenFd_;
            descriptor.events = POLLIN;

            const int ready = ::poll(&descriptor, 1, 100);
            if (ready <= 0) {
                continue;
            }

            const int client = ::accept(listenFd_, nullptr, nullptr);
            if (client >= 0) {
                accepted_.fetch_add(1);
                ::close(client);
            }
        }
    }

    int listenFd_ = -1;
    int port_ = 0;
    std::atomic<bool> running_{false};
    std::atomic<int> accepted_{0};
    std::thread worker_;
};

/// Извлекает транспортный протокол из директивы `proto` профиля.
///
/// Возвращает "udp" по умолчанию: так ведёт себя сам OpenVPN.
std::string extractProto(const std::string &profile) {
    std::istringstream stream(profile);
    std::string line;
    while (std::getline(stream, line)) {
        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }
        std::istringstream fields(line);
        std::string directive;
        if (!(fields >> directive) || directive != "proto") {
            continue;
        }
        std::string proto;
        if (fields >> proto) {
            return proto;
        }
    }
    return "udp";
}

/// Извлекает адрес и порт сервера из директивы `remote` профиля.
///
/// Возвращает false, если в профиле нет директивы `remote`.
bool extractRemote(const std::string &profile, std::string &host, int &port) {
    std::istringstream stream(profile);
    std::string line;
    while (std::getline(stream, line)) {
        const auto comment = line.find_first_of("#;");
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }
        std::istringstream fields(line);
        std::string directive;
        if (!(fields >> directive) || directive != "remote") {
            continue;
        }
        if (!(fields >> host)) {
            continue;
        }
        std::string portText;
        if (!(fields >> portText)) {
            port = 1194;
            return true;
        }
        try {
            port = std::stoi(portText);
        } catch (const std::exception &) {
            port = 1194;
        }
        return true;
    }
    return false;
}

/// Проверяет доступность сервера: пробует установить соединение того же
/// транспорта, который указан в профиле.
///
/// Для UDP соединение не устанавливается: вместо него отправляется пустой
/// дейтаграмм, а доступность определяется по отсутствию ошибки.
/// Проверяется только доступность адреса, а не работоспособность протокола
/// OpenVPN.
bool probeServer(const std::string &host, int port, const std::string &proto) {
#if !defined(_WIN32)
    const bool overUdp = proto == "udp" || proto == "udp6";

    addrinfo hints{};
    hints.ai_family = AF_UNSPEC;
    hints.ai_socktype = overUdp ? SOCK_DGRAM : SOCK_STREAM;

    addrinfo *resolved = nullptr;
    const std::string service = std::to_string(port);
    if (getaddrinfo(host.c_str(), service.c_str(), &hints, &resolved) != 0 || resolved == nullptr) {
        return false;
    }

    bool reachable = false;
    for (addrinfo *entry = resolved; entry != nullptr && !reachable; entry = entry->ai_next) {
        const int handle = ::socket(entry->ai_family, entry->ai_socktype, entry->ai_protocol);
        if (handle < 0) {
            continue;
        }

        // Неблокирующее соединение с таймаутом: проверка не должна зависнуть
        // на недоступном адресе.
        const int flags = fcntl(handle, F_GETFL, 0);
        fcntl(handle, F_SETFL, flags | O_NONBLOCK);

        if (overUdp) {
            // Для UDP «соединение» не устанавливается: достаточно
            // отправить пустой дейтаграмм и убедиться, что адрес
            // достижим.
            // Дейтаграмма отправляется явным адресом: неподключённый
            // UDP-сокет не принимает `send` без адреса назначения.
            const ssize_t sent = ::sendto(handle, "", 0, 0, entry->ai_addr,
                                          entry->ai_addrlen);
            if (sent >= 0) {
                reachable = true;
            }
            ::close(handle);
            continue;
        }

        int result = ::connect(handle, entry->ai_addr, entry->ai_addrlen);
        if (result != 0 && errno == EINPROGRESS) {
            fd_set writable;
            FD_ZERO(&writable);
            FD_SET(handle, &writable);
            timeval timeout{2, 0};
            result = ::select(handle + 1, nullptr, &writable, nullptr, &timeout);
            if (result > 0) {
                int error = 0;
                socklen_t length = sizeof(error);
                if (getsockopt(handle, SOL_SOCKET, SO_ERROR, &error, &length) == 0 && error == 0) {
                    reachable = true;
                }
            }
        } else if (result == 0) {
            reachable = true;
        }

        ::close(handle);
    }

    freeaddrinfo(resolved);
    return reachable;
#else
    (void)host;
    (void)port;
    return false;
#endif
}

/// Результат одного цикла подключения и отключения.
struct CycleResult {
    bool connected = false;
    bool transportFailed = false;
    bool errored = false;
    bool timedOut = false;
    std::string errorMessage;
};

/// Выполняет один цикл: создаёт сессию, запускает подключение, дожидается
/// завершения попытки подключения и останавливает сессию.
///
/// Ядро OpenVPN 3 при обрыве транспорта не завершает попытку, а перезапускает
/// соединение с задержкой в 2 секунды. Поэтому «завершением попытки» считается
/// одно из трёх событий: установленное соединение, ошибка транспорта или
/// ошибка сессии. В любом случае сессия останавливается явно — это и есть
/// отключение в цикле.
CycleResult runCycle(const std::string &id, const std::string &profile,
                     const std::string &username, const std::string &password) {
    CycleResult result;

    std::mutex mutex;
    std::condition_variable wakeup;
    bool terminal = false;
    bool connected = false;
    bool transportFailed = false;
    bool errored = false;
    std::string errorMessage;

    Session session(id, "stress-profile");

    // Тест не имеет права менять системные настройки DNS: push-опции DNS
    // отбрасываются ядром.
    zae::core::SessionOptions options;
    options.applySystemDns = false;

    const std::string startError = session.start(
        profile,
        [&](const SessionEvent &event) {
            if (verboseEvents()) {
                std::cout << "    [событие] вид " << static_cast<int>(event.kind) << ": "
                          << event.message << std::endl;
            }
            switch (event.kind) {
            case SessionEvent::Kind::StateChanged:
                if (event.state == SessionState::Connected) {
                    connected = true;
                    std::lock_guard<std::mutex> lock(mutex);
                    terminal = true;
                    wakeup.notify_all();
                }
                break;
            case SessionEvent::Kind::Error:
                errored = true;
                errorMessage = event.message;
                {
                    std::lock_guard<std::mutex> lock(mutex);
                    terminal = true;
                    wakeup.notify_all();
                }
                break;
            case SessionEvent::Kind::Log:
                // Транспортная ошибка означает, что попытка подключения
                // завершилась неудачей: ядро перезапустит соединение само,
                // но циклу этого достаточно.
                if (event.message.find("Transport Error") != std::string::npos) {
                    transportFailed = true;
                    {
                        std::lock_guard<std::mutex> lock(mutex);
                        terminal = true;
                        wakeup.notify_all();
                    }
                }
                break;
            default:
                break;
            }
        },
        options);

    if (!startError.empty()) {
        result.errored = true;
        result.errorMessage = startError;
        return result;
    }

    // Учётные данные передаются заранее: сессия принимает их, когда
    // сервер запрашивает аутентификацию.
    if (!username.empty() || !password.empty()) {
        session.provideCredentials(username, password);
    }

    {
        std::unique_lock<std::mutex> lock(mutex);
        if (!wakeup.wait_for(lock, kCycleTimeout, [&terminal] { return terminal; })) {
            result.timedOut = true;
        }
    }

    // Немного ждём после установления соединения: цикл должен проверить
    // и отключение, а не только подключение.
    if (connected) {
        std::this_thread::sleep_for(kConnectedHold);
    }

    // Остановка сессии: она дожидается завершения рабочего потока и
    // освобождает транспортные ресурсы.
    session.stop();

    result.connected = connected;
    result.transportFailed = transportFailed;
    result.errored = errored;
    if (!errorMessage.empty()) {
        result.errorMessage = errorMessage;
    } else if (transportFailed) {
        result.errorMessage = "транспортная ошибка (сервер не ответил)";
    }

    return result;
}

/// Форматирует объём памяти в удобном виде.
std::string formatBytes(std::uint64_t bytes) {
    std::ostringstream stream;
    stream << bytes / 1024 << " КиБ (" << bytes << " Б)";
    return stream.str();
}

} // namespace

int main(int argc, char **argv) {
    std::cout << "zae native stress test" << std::endl;
    std::cout << "источник показателей: " << zae::stress::resourceProbeName() << std::endl;
    std::cout << "допустимый прирост памяти: " << formatBytes(maxRssGrowthBytes())
              << (kAddressSanitizerEnabled
                      ? " (сборка с AddressSanitizer: рост памяти объясняется карантином "
                        "санитайзера, утечки ловит сам AddressSanitizer)"
                      : "")
              << std::endl;

    int cycleCount = environmentInt("ZAE_STRESS_CYCLES", kDefaultCycleCount);
    for (int i = 1; i < argc; ++i) {
        const std::string argument = argv[i];
        if (argument == "--cycles" && i + 1 < argc) {
            cycleCount = environmentInt("ZAE_STRESS_CYCLES", kDefaultCycleCount);
            try {
                const int value = std::stoi(argv[++i]);
                if (value > 0) {
                    cycleCount = value;
                }
            } catch (const std::exception &) {
                // Некорректное значение игнорируется: остаётся значение по
                // умолчанию из переменной окружения.
            }
        }
    }

    std::cout << "число циклов: " << cycleCount << std::endl;

    // --- Определение режима: доступен ли тестовый сервер --------------------

    const std::string profilePath = environment("ZAE_STRESS_PROFILE");
    const std::string username = environment("ZAE_STRESS_USERNAME");
    const std::string password = environment("ZAE_STRESS_PASSWORD");

    std::string serverProfile;
    std::string serverHost;
    int serverPort = 1194;

    bool serverAvailable = false;
    std::string unavailableReason;

    if (profilePath.empty()) {
        unavailableReason = "профиль тестового сервера не задан (ZAE_STRESS_PROFILE)";
    } else if (!readFile(profilePath, serverProfile)) {
        unavailableReason = "профиль тестового сервера не читается: " + profilePath;
    } else if (!extractRemote(serverProfile, serverHost, serverPort)) {
        unavailableReason = "в профиле нет директивы remote: " + profilePath;
    } else {
        const std::string overrideAddress = environment("ZAE_STRESS_SERVER");
        if (!overrideAddress.empty()) {
            const auto separator = overrideAddress.rfind(':');
            if (separator != std::string::npos) {
                serverHost = overrideAddress.substr(0, separator);
                try {
                    serverPort = std::stoi(overrideAddress.substr(separator + 1));
                } catch (const std::exception &) {
                    // Некорректный порт: оставляем порт из профиля.
                }
            } else {
                serverHost = overrideAddress;
            }
        }

        const std::string serverProto = extractProto(serverProfile);

        if (!probeServer(serverHost, serverPort, serverProto)) {
            unavailableReason = "сервер " + serverHost + ":" + std::to_string(serverPort) +
                                " недоступен";
        } else {
            serverAvailable = true;
        }
    }

    std::string profile;
    LocalTcpServer localServer;

    if (serverAvailable) {
        std::cout << "режим: тестовый сервер " << serverHost << ":" << serverPort
                  << " доступен, циклы идут к серверу" << std::endl;
        profile = serverProfile;
    } else {
        std::cout << "[ИНФО] Тестовый сервер недоступен: " << unavailableReason << "." << std::endl;
        std::cout << "[ИНФО] Сетевая часть теста пропущена. Выполняются циклы против "
                     "локального TCP-сервера на loopback: внешняя сеть и права root не "
                     "требуются."
                  << std::endl;

        if (!localServer.start()) {
            std::cout << "[ОШИБКА] Не удалось запустить локальный TCP-сервер" << std::endl;
            return 1;
        }

        std::cout << "[ИНФО] Локальный сервер слушает 127.0.0.1:" << localServer.port()
                  << " и закрывает каждое соединение сразу: цикл проходит путь "
                     "«подключение → обрыв транспорта → отключение»"
                  << std::endl;

        profile = std::string(kLocalProfileBody) + "remote 127.0.0.1 " +
                  std::to_string(localServer.port()) + "\n";
    }

    // --- Базовые показатели до первого цикла -------------------------------

    const int fdBefore = zae::stress::openFileDescriptorCount();
    const std::uint64_t rssBefore = zae::stress::residentMemoryBytes();

    std::cout << "--- состояние до первого цикла ---" << std::endl;
    std::cout << "  открытых дескрипторов: " << fdBefore << std::endl;
    std::cout << "  резидентная память:    " << formatBytes(rssBefore) << std::endl;

    // --- Циклы подключения и отключения --------------------------------------

    int connectedCycles = 0;
    int transportFailedCycles = 0;
    int erroredCycles = 0;
    int timedOutCycles = 0;
    int fdMax = fdBefore;
    std::string firstError;
    std::vector<int> fdPerCycle;
    fdPerCycle.reserve(static_cast<std::size_t>(cycleCount));

    for (int cycle = 1; cycle <= cycleCount; ++cycle) {
        const std::string id = "stress-" + std::to_string(cycle);
        const CycleResult result = runCycle(id, profile, username, password);

        if (result.connected) {
            ++connectedCycles;
        }
        if (result.transportFailed) {
            ++transportFailedCycles;
        }
        if (result.errored) {
            ++erroredCycles;
            if (firstError.empty()) {
                firstError = result.errorMessage;
            }
        }
        if (result.timedOut) {
            ++timedOutCycles;
        }

        const int fdNow = zae::stress::openFileDescriptorCount();
        fdPerCycle.push_back(fdNow);
        if (fdNow > fdMax) {
            fdMax = fdNow;
        }

        // Контрольные точки: по ним видно, растёт ли число дескрипторов
        // по ходу серии.
        if (cycle == 1 || cycle == cycleCount / 4 || cycle == cycleCount / 2 ||
            cycle == (3 * cycleCount) / 4 || cycle == cycleCount) {
            std::cout << "  цикл " << cycle << ": дескрипторов " << fdNow
                      << ", память " << formatBytes(zae::stress::residentMemoryBytes())
                      << std::endl;
        }
    }

    // --- Итоговые показатели ------------------------------------------------

    const int fdAfter = zae::stress::openFileDescriptorCount();
    const std::uint64_t rssAfter = zae::stress::residentMemoryBytes();

    std::cout << "--- итог ---" << std::endl;
    std::cout << "  циклов выполнено:            " << cycleCount << std::endl;
    std::cout << "  циклов с соединением:        " << connectedCycles << std::endl;
    std::cout << "  циклов с транспортной ошибкой: " << transportFailedCycles << std::endl;
    std::cout << "  циклов с ошибкой сессии:      " << erroredCycles << std::endl;
    std::cout << "  циклов с таймаутом:           " << timedOutCycles << std::endl;
    if (!serverAvailable) {
        std::cout << "  соединений принято локальным сервером: " << localServer.acceptedConnections()
                  << std::endl;
    }
    std::cout << "  дескрипторов до / после:      " << fdBefore << " / " << fdAfter
              << " (максимум " << fdMax << ")" << std::endl;
    std::cout << "  память до / после:            " << formatBytes(rssBefore) << " / "
              << formatBytes(rssAfter) << std::endl;
    if (!firstError.empty()) {
        std::cout << "  первая ошибка подключения:     " << firstError << std::endl;
    }

    // --- Проверка допустимых отклонений ---------------------------------------

    int failures = 0;

    const auto check = [&failures](bool condition, const std::string &what) {
        if (condition) {
            std::cout << "  OK   " << what << std::endl;
        } else {
            std::cout << "  FAIL " << what << std::endl;
            ++failures;
        }
    };

    const int fdGrowth = fdAfter - fdBefore;
    check(fdGrowth <= kMaxFdGrowth,
          "число открытых дескрипторов выросло не более чем на " +
              std::to_string(kMaxFdGrowth) + " (прирост " + std::to_string(fdGrowth) + ")");

    const std::uint64_t rssGrowth = rssAfter > rssBefore ? rssAfter - rssBefore : 0;
    const std::uint64_t rssLimit = maxRssGrowthBytes();
    check(rssGrowth <= rssLimit,
          "потребление памяти выросло не более чем на " + formatBytes(rssLimit) +
              " (прирост " + formatBytes(rssGrowth) + ")");

    // Медленная утечка не видна по итоговому значению, если она
    // компенсируется чьим-то закрытием: сравниваем вторую половину серии
    // с её началом.
    if (fdPerCycle.size() >= 2) {
        const std::size_t half = fdPerCycle.size() / 2;
        const int fdHalf = fdPerCycle[half];
        const int fdTailGrowth = fdAfter - fdHalf;
        check(fdTailGrowth <= kMaxFdGrowth,
              "число дескрипторов во второй половине серии выросло не более чем на " +
                  std::to_string(kMaxFdGrowth) + " (прирост " + std::to_string(fdTailGrowth) +
                  ")");
    }

    check(timedOutCycles == 0, "ни один цикл не завершился по таймауту");

    if (failures > 0) {
        std::cout << "ПРОВАЛЕНО проверок: " << failures << std::endl;
        return 1;
    }

    std::cout << "Все проверки пройдены" << std::endl;
    return 0;
}
