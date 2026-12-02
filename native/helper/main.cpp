// Привилегированный помощник ZAE для macOS.
//
// Помощник поднимает VPN-сессии ядра OpenVPN 3 Core. Ядро разбирает
// push-опции сервера и передаёт результат сетевому адаптеру (TunBuilderBase):
// адаптер создаёт интерфейс utun, настраивает адреса и маршруты и применяет
// DNS. Поэтому помощнику достаточно проверить конфликт маршрутов до
// подключения и корректно завершить сессию.
//
// В M2 добавляется режим LaunchDaemon с IPC-сервером.

#include <atomic>
#include <array>
#include <chrono>
#include <csignal>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <mutex>
#include <sstream>
#include <string>
#include <thread>
#include <vector>

#include <poll.h>
#include <unistd.h>

#include "network_state.hpp"
#include "ipc_service.hpp"
#include "zae/ipc/client.hpp"
#include "zae/ipc/protocol.hpp"
#include "zae/core/config_validator.hpp"
#include "zae/core/mac_dns.hpp"
#include "zae/core/mac_kill_switch.hpp"
#include "zae/core/mac_tun_adapter.hpp"
#include "zae/core/session_manager.hpp"

namespace {

std::atomic<bool> g_interrupted{false};

extern "C" void handleSignal(int) {
    g_interrupted.store(true);
}

void printUsage() {
    std::cout << "zae-helper — привилегированный помощник ZAE (macOS)\n"
              << "\n"
              << "Использование:\n"
              << "  zae-helper --version\n"
              << "  zae-helper --serve [--socket <путь>] [--allowed-uid <uid>]\n"
              << "      [--log <путь>] [--audit <путь>] [--handshake-timeout <мс>]\n"
              << "  zae-helper --daemon\n"
              << "  zae-helper --check-config <файл.ovpn>\n"
              << "  zae-helper --allowed-directives\n"
              << "  zae-helper --connect <файл.ovpn> [<файл.ovpn> ...]\n"
              << "      [--user <логин>] [--pass <пароль>] [--response <ответ на challenge>]\n"
              << "  zae-helper --network-state\n"
              << "  zae-helper --dns-state\n"
              << "  zae-helper --dns-selftest\n"
              << "  zae-helper --dns-fallback-test\n"
              << "  zae-helper --dns-damage-test\n"
              << "  zae-helper --restore-dns\n"
              << "  zae-helper --ipc <команда> [--socket <путь>]\n"
              << "      --ipc list            список активных сессий\n"
              << "      --ipc connect <профиль> [--user <логин>] [--pass <пароль>]\n"
              << "      --ipc state <сессия>  состояние сессии\n"
              << "      --ipc stop <сессия>   остановка сессии\n"
              << "      --ipc ping            проверка живости помощника\n"
              << "  zae-helper --dns-ownership\n"              << "  zae-helper --dns-set <setup|state> <адрес>\n"
              << "\n"
              << "В режиме --connect помощник принимает команды в стандартном вводе:\n"
              << "  stop <идентификатор сессии> — остановить сессию\n"
              << "  state                     — вывести состояния сессий\n"
              << "  quit                      — остановить все сессии и выйти\n";
}

std::string readFile(const std::string& path, bool& ok) {
    std::ifstream file(path);
    if (!file) {
        ok = false;
        return {};
    }
    ok = true;
    return std::string((std::istreambuf_iterator<char>(file)), std::istreambuf_iterator<char>());
}

/// Признак того, что профиль перенаправляет весь трафик в туннель.
///
/// Используется только для диагностики: решение о конфликте маршрутов
/// принимает менеджер сессий (zae::core::SessionManager), который сравнивает
/// маршрутные планы всех активных соединений.
bool isFullTunnelProfile(const std::string& config) {
    std::istringstream stream(config);
    std::string line;
    while (std::getline(stream, line)) {
        const auto hash = line.find('#');
        if (hash != std::string::npos) {
            line = line.substr(0, hash);
        }
        if (line.rfind("redirect-gateway", 0) == 0) {
            return true;
        }
    }
    return false;
}

void printNetworkState() {
    const auto route = zae::helper::queryDefaultRoute();
    std::cout << "Маршрут по умолчанию: ";
    if (route.valid) {
        std::cout << route.gateway << " (" << route.interface << ')';
    } else {
        std::cout << "не найден";
    }
    std::cout << '\n';

    const auto utuns = zae::helper::activeUtunInterfaces();
    std::cout << "Активные интерфейсы utun: ";
    if (utuns.empty()) {
        std::cout << "нет";
    } else {
        for (size_t i = 0; i < utuns.size(); ++i) {
            if (i > 0) {
                std::cout << ", ";
            }
            std::cout << utuns[i];
        }
    }
    std::cout << '\n';

    std::cout << "Full-tunnel активен: " << (zae::helper::isFullTunnelActive() ? "да" : "нет")
              << '\n';
}

/// Выводит состояние DNS в динамическом хранилище SystemConfiguration.
///
/// Формат — «ключ: значение», по одному ключу на строку: так вывод удобно
/// разбирать в проверочных скриптах.
///
/// Ключ service-servers содержит адреса DNS из конфигурации primary-сервиса.
/// Именно их macOS применяет к системе: записи динамического хранилища
/// (setup-servers) система откатывает.
void printDnsState() {
    const auto dns = zae::helper::queryDnsState();
    std::cout << "valid: " << (dns.valid ? "yes" : "no") << '\n';
    std::cout << "primary-service: " << dns.primaryService << '\n';
    std::cout << "service-servers: ";
    const auto servers = zae::core::macdns::effectiveServers();
    for (size_t i = 0; i < servers.size(); ++i) {
        if (i != 0) std::cout << ' ';
        std::cout << servers[i];
    }
    std::cout << '\n';
    std::cout << "setup-servers: " << dns.setupServers << '\n';
    std::cout << "setup-search-domains: " << dns.setupSearchDomains << '\n';
    std::cout << "state-servers: " << dns.stateServers << '\n';
    std::cout << "split-servers: " << dns.splitServers << '\n';
    std::cout << "split-domains: " << dns.splitDomains << '\n';
    // Действующие резолверы системы: их берёт из вывода `scutil --dns`.
    // Они могут отличаться от настроенных адресов: другой клиент OpenVPN
    // умеет возвращать свои адреса и перехватывать слот DNS.
    std::cout << "effective-servers: ";
    const auto effective = zae::core::macdns::effectiveDnsServers();
    for (size_t i = 0; i < effective.size(); ++i) {
        if (i != 0) std::cout << ' ';
        std::cout << effective[i];
    }
    std::cout << '\n';
    std::cout << "ownership: " << zae::core::macdns::ownershipState() << '\n';
    std::cout << "foreign-artifacts: "
              << (zae::core::macdns::upstreamArtifactsPresent() ? "yes" : "no") << '\n';
    std::cout << "conflict: "
              << (zae::core::macdns::conflictDetected() ? "yes" : "no") << '\n';
}

/// Учётные данные, передаваемые помощнику из командной строки.
struct Credentials {
    std::string username;
    std::string password;
    bool valid = false;
};
Credentials g_credentials;

/// Ответ на текстовый challenge (crtext), передаваемый из командной строки.
std::string g_challengeResponse;
bool g_challengeResponseValid = false;

/// Сессии, ожидающие повторной передачи учётных данных.
std::vector<std::pair<std::string, std::shared_ptr<std::atomic<bool>>>> g_authFlags;

/// Сессии, ожидающие ответа на текстовый challenge.
std::vector<std::pair<std::string, std::shared_ptr<std::atomic<bool>>>> g_challengeFlags;

/// Поднимает одну сессию и печатает её события.
bool connectProfile(zae::core::SessionManager& manager, const std::string& path,
                    std::mutex& outputMutex) {
    bool ok = false;
    const auto config = readFile(path, ok);
    if (!ok) {
        std::cerr << "Не удалось открыть файл: " << path << '\n';
        return false;
    }

    const auto validation = zae::core::validateConfig(config);
    if (!validation.valid) {
        std::cerr << "Конфигурация отклонена: " << validation.error << '\n';
        return false;
    }

    // Конфликт маршрутов: второй full-tunnel отклоняется, пока маршрут по
    // умолчанию уже перенаправлен в туннель. Решение принимает менеджер
    // сессий: он сравнивает маршрутные планы всех активных соединений и
    // отклоняет конфликтующие. Дополнительная системная проверка нужна,
    // когда маршрут по умолчанию перенаправлен не нашим соединением.
    if (isFullTunnelProfile(config) && zae::helper::isFullTunnelActive()) {
        const auto route = zae::helper::queryDefaultRoute();
        std::cerr << "Отказано: маршрут по умолчанию уже перенаправлен в " << route.interface
                  << ". Второе full-tunnel соединение недопустимо.\n";
        return false;
    }

    const auto profileId = path;
    std::shared_ptr<std::atomic<bool>> needsAuth = std::make_shared<std::atomic<bool>>(false);
    std::shared_ptr<std::atomic<bool>> needsChallenge = std::make_shared<std::atomic<bool>>(false);

    // Идентификатор сессии известен только после createSession, поэтому он
    // хранится в общей ячейке: события помечаются им, чтобы параллельные
    // соединения не путались в выводе.
    auto sessionIdCell = std::make_shared<std::string>();

    // Сетевой адаптер macOS: получает от ядра адреса, маршруты и DNS,
    // рассчитанные из push-опций сервера, и применяет их к системе.
    zae::core::SessionOptions options;
    options.tun = std::make_shared<zae::core::MacTunAdapter>();

    const auto id = manager.createSession(
        profileId, config,
        [&outputMutex, needsAuth, needsChallenge, sessionIdCell](const zae::core::SessionEvent& event) {
            std::lock_guard<std::mutex> lock(outputMutex);
            const auto& sessionId = *sessionIdCell;

            switch (event.kind) {
            case zae::core::SessionEvent::Kind::StateChanged:
                std::cout << '[' << sessionId << " состояние] "
                          << static_cast<int>(event.state) << '\n';
                break;
            case zae::core::SessionEvent::Kind::AuthRequired:
                std::cout << '[' << sessionId << " учётные данные] "
                          << (event.challenge.isDynamic ? "динамический challenge: "
                                                        : "нужен ввод: ")
                          << event.challenge.challenge << '\n';
                if (event.challenge.isDynamic) {
                    // Текстовый challenge: ответ уходит по control-каналу,
                    // сессия при этом не прерывается.
                    needsChallenge->store(true);
                } else {
                    needsAuth->store(true);
                }
                break;
            case zae::core::SessionEvent::Kind::Stats:
                std::cout << '[' << sessionId << " статистика] принято " << event.stats.bytesIn
                          << " Б, отправлено " << event.stats.bytesOut << " Б\n";
                break;
            case zae::core::SessionEvent::Kind::Error:
                std::cout << '[' << sessionId << " ошибка] " << event.message << '\n';
                break;
            case zae::core::SessionEvent::Kind::Log:
                std::cout << '[' << sessionId << " журнал] " << event.message << '\n';
                break;
            }
            std::cout.flush();
        },
        std::move(options));

    *sessionIdCell = id;

    // Учётные данные передаются сразу после создания сессии: если сервер
    // уже запросил ввод, он будет обработан при первом обращении.
    if (g_credentials.valid) {
        auto session = manager.session(id);
        if (session) {
            session->provideCredentials(g_credentials.username, g_credentials.password);
        }
    }

    std::cout << "Сессия " << id << " запущена для профиля " << path << '\n';
    g_authFlags.emplace_back(id, needsAuth);
    g_challengeFlags.emplace_back(id, needsChallenge);
    return true;
}

/// Выполняет одну команду канала управления.
void handleCommand(const std::string& line,
                   zae::core::SessionManager& manager,
                   std::mutex& outputMutex) {
    std::istringstream stream(line);
    std::string command;
    stream >> command;

    if (command == "stop") {
        std::string sessionId;
        stream >> sessionId;
        if (sessionId.empty()) {
            std::lock_guard<std::mutex> lock(outputMutex);
            std::cout << "команда stop требует идентификатор сессии\n";
            std::cout.flush();
            return;
        }
        {
            std::lock_guard<std::mutex> lock(outputMutex);
            std::cout << "остановка сессии " << sessionId << '\n';
            std::cout.flush();
        }
        // stopSession() ждёт завершения потока подключения, а поток может
        // прислать событие, которое печатается под тем же мьютексом:
        // блокировку здесь снимать нельзя.
        manager.stopSession(sessionId);
    } else if (command == "state") {
        std::lock_guard<std::mutex> lock(outputMutex);
        std::cout << "--- состояния ---\n";
        for (const auto& [sessionId, session] : manager.sessions()) {
            std::cout << "[" << sessionId << "] состояние="
                      << static_cast<int>(session->state()) << '\n';
        }
        std::cout.flush();
    } else if (command == "quit") {
        g_interrupted.store(true);
    } else if (command.empty()) {
        return;
    } else {
        std::lock_guard<std::mutex> lock(outputMutex);
        std::cout << "неизвестная команда: " << command << '\n';
        std::cout.flush();
    }
}

/// Читает команды из стандартного ввода и управляет сессиями.
///
/// Канал нужен для проверок: сценарий останавливает одну из параллельных
/// сессий и смотрит, что произошло с системными настройками. В M2 тот же
/// канал заменяется IPC-сервером LaunchDaemon.
///
/// Чтение выполняется через poll(): так поток завершается по флагу
/// прерывания, а не блокируется в getline навечно.
void runCommandLoop(zae::core::SessionManager& manager, std::mutex& outputMutex) {
    std::string buffer;
    std::array<char, 512> chunk{};

    while (!g_interrupted.load()) {
        struct pollfd descriptor {};
        descriptor.fd = STDIN_FILENO;
        descriptor.events = POLLIN;

        const int ready = ::poll(&descriptor, 1, 200);
        if (ready <= 0) {
            continue;
        }

        const auto read = ::read(STDIN_FILENO, chunk.data(), chunk.size());
        if (read <= 0) {
            // Стандартный ввод закрыт: команды больше не поступят. Помощник
            // при этом продолжает работать — его останавливает сигнал.
            return;
        }

        buffer.append(chunk.data(), static_cast<size_t>(read));

        size_t position = 0;
        while ((position = buffer.find('\n')) != std::string::npos) {
            const auto line = buffer.substr(0, position);
            buffer.erase(0, position + 1);
            handleCommand(line, manager, outputMutex);
        }
    }
}
} // namespace

/// Восстанавливает настройки DNS, оставшиеся после аварийного завершения.
///
/// Файл состояния удаляется помощником при штатном разрыве сессии, поэтому
/// его наличие означает, что прошлый процесс был завершён аварийно.
void restoreStaleDnsState() {
    if (!zae::core::macdns::restoreFromStateFile()) {
        return;
    }
    std::cout << "zae-helper: настройки DNS восстановлены после аварийного завершения\n";
}

/// Самопроверка механизма управления DNS.
///
/// Проверки модуля DNS применимы, только если слот DNS свободен.
///
/// Если слот держит посторонний клиент OpenVPN, ZAE по замыслу не
/// применяет адреса: адреса чужого клиента проверять нечем, а попытка
/// записи привела бы к борьбе за слот. В такой ситуации проверка
/// недействительна, и это не поломка: возвращается отдельный код, по
/// которому вызывающий скрипт отмечает замечание вместо ошибки.
constexpr int kDnsCheckSkipped = 2;

/// true, если проверки модуля DNS применимы.
bool dnsChecksApplicable()
{
    if (zae::core::macdns::foreignClientOwnsSlot()) {
        std::cout << "  ПРОМЕХА: слот DNS занят другим клиентом OpenVPN — "
                     "проверка неприменима, адреса ZAE не применяются\n";
        return false;
    }
    return true;
}

/// Проверка безопасна: она применяет те же адреса, что система уже
/// использует, поэтому работоспособность DNS не меняется. Проверяются все
/// этапы: запись в конфигурацию сервиса, чтение результата и восстановление
/// исходного состояния.
int runDnsSelfTest() {
    const auto before = zae::core::macdns::systemResolvers();
    if (before.empty()) {
        std::cout << "Самопроверка DNS: не удалось определить действующие резолверы\n";
        return 1;
    }
    const auto originalService = zae::core::macdns::effectiveServers();

    std::cout << "Самопроверка DNS\n";
    if (!dnsChecksApplicable()) {
        return kDnsCheckSkipped;
    }
    std::cout << "  исходные резолверы:";
    for (const auto& server : before) {
        std::cout << ' ' << server;
    }
    std::cout << '\n';

    zae::core::macdns::DnsSettings settings;
    settings.servers = before;

    std::string error;
    if (!zae::core::macdns::apply(settings, &error)) {
        std::cout << "  ПРОВАЛ: применить DNS не удалось: " << error << '\n';
        return 1;
    }
    std::cout << "  применение: " << zae::core::macdns::describe() << '\n';

    const auto applied = zae::core::macdns::effectiveServers();
    if (applied != before) {
        std::cout << "  ПРОВАЛ: система приняла другие адреса\n";
        zae::core::macdns::restore();
        return 1;
    }
    std::cout << "  чтение результата: адреса совпадают\n";

    if (!zae::core::macdns::restore(&error)) {
        std::cout << "  ПРОВАЛ: восстановить DNS не удалось: " << error << '\n';
        return 1;
    }
    std::cout << "  восстановление: выполнено\n";

    const auto restored = zae::core::macdns::effectiveServers();
    if (restored != originalService) {
        std::cout << "  ПРОВАЛ: после восстановления ручные адреса не те же, что были\n";
        return 1;
    }

    std::cout << "Самопроверка DNS пройдена\n";
    return 0;
}

/// Проверка устойчивости к потере DNS.
///
/// Сценарий повторяет реальную аварию: штатный механизм ядра при разрыве
/// туннеля удаляет ручные адреса DNS, и система остаётся без рабочего
/// резолвера. Проверка убеждается, что ZAE в такой ситуации немедленно
/// возвращает системе рабочий DNS.
int runDnsDamageTest() {
    std::cout << "Проверка устойчивости к потере DNS\n";

    if (!dnsChecksApplicable()) {
        return kDnsCheckSkipped;
    }

    const auto before = zae::core::macdns::systemResolvers();
    if (before.empty()) {
        std::cout << "  ПРОВАЛ: не удалось определить действующие резолверы\n";
        return 1;
    }
    std::cout << "  действующие резолверы:";
    for (const auto& server : before) {
        std::cout << ' ' << server;
    }
    std::cout << '\n';

    if (geteuid() != 0) {
        std::cout << "  ПРОВАЛ: проверка требует прав root (очистка слоёв настроек)\n";
        return 1;
    }

    // Исходные ручные адреса сервиса: их нужно вернуть в неизменном виде.
    const auto originalManual = zae::core::macdns::effectiveServers();

    // Имитация реальной аварии: ручные адреса убираются из конфигурации
    // сервиса, а применённое состояние очищается — именно так система
    // остаётся без работающего резолвера.
    //
    // Заметим: конфигурация сервиса изменяется тем же путём, что и в
    // рабочем коде ZAE. Иначе проверка была бы недействительной: сбой
    // конфигурации, записанной в динамическое хранилище, система
    // откатывает, и DNS продолжает работать.
    zae::core::macdns::rememberFallbackServers(before);
    std::string writeError;
    if (!zae::core::macdns::writeSystemServers({}, &writeError)) {
        std::cout << "  ПРОВАЛ: не удалось очистить конфигурацию DNS: " << writeError << '\n';
        return 1;
    }
    if (!zae::helper::applyDnsServers("state", "")) {
        std::cout << "  ПРОВАЛ: не удалось имитировать сброс DNS\n";
        zae::core::macdns::writeSystemServers(originalManual, &writeError);
        return 1;
    }
    std::cout << "  имитация сброса DNS выполнена\n";

    if (zae::helper::resolvesHostname("example.com", 5)) {
        std::cout << "  ПРОВАЛ: после имитации сброса система всё ещё разрешает имена\n";
        std::cout << "  (сброс не воспроизведён, проверка недействительна)\n";
        return 1;
    }
    std::cout << "  система не разрешает имена — сбой воспроизведён\n";

    std::string error;
    if (!zae::core::macdns::ensureFunctional(&error)) {
        // Страховка: если механизм не справился, адреса возвращаются
        // напрямую. Проверка не должна оставлять машину без DNS.
        std::cout << "  восстановление не сработало: " << error << ", применяем адреса напрямую\n";
        std::string writeError;
        zae::core::macdns::writeSystemServers(before, &writeError);
        std::cout << "  ПРОВАЛ: рабочий DNS не восстановлен\n";
        return 1;
    }
    std::cout << "  рабочий DNS восстановлен\n";

    if (!zae::helper::resolvesHostname("example.com", 15)) {
        std::cout << "  ПРОВАЛ: система не разрешает имена после восстановления\n";
        std::string writeError;
        zae::core::macdns::writeSystemServers(originalManual, &writeError);
        return 1;
    }
    std::cout << "  система разрешает имена\n";

    // Возвращаем исходное состояние, чтобы проверка ничего не меняла.
    zae::core::macdns::writeSystemServers(originalManual, &writeError);
    std::cout << "Проверка устойчивости к потере DNS пройдена\n";
    return 0;
}

/// Проверка отсутствия утечек DNS.
///
/// Вторая фаза самопроверки: применяется недостижимый адрес (тестовая
/// подсеть TEST-NET-3). Прежние системные резолверы добавляться к нему не
/// должны: иначе запросы имени ушли бы локальному резолверу в обход
/// туннеля. После проверки настройки восстанавливаются, и система обязана
/// снова разрешать имена.
int runDnsFallbackTest() {
    const auto working = zae::core::macdns::systemResolvers();
    if (working.empty()) {
        std::cout << "Проверка утечек DNS: не удалось определить действующие резолверы\n";
        return 1;
    }
    const auto originalService = zae::core::macdns::effectiveServers();

    if (!dnsChecksApplicable()) {
        return kDnsCheckSkipped;
    }

    constexpr const char* unreachable = "203.0.113.1";

    zae::core::macdns::DnsSettings settings;
    settings.servers.push_back(unreachable);

    std::string error;
    if (!zae::core::macdns::apply(settings, &error)) {
        std::cout << "ПРОВАЛ: применить DNS не удалось: " << error << '\n';
        return 1;
    }

    const auto applied = zae::core::macdns::effectiveServers();
    std::cout << "Применённые адреса:";
    for (const auto& server : applied) {
        std::cout << ' ' << server;
    }
    std::cout << '\n';

    // В списке должен быть только адрес туннеля: прежние системные
    // резолверы — это и есть утечка.
    bool ok = !applied.empty() && applied.front() == unreachable;
    for (const auto& server : working) {
        if (std::find(applied.begin(), applied.end(), server) != applied.end()) {
            ok = false;
        }
    }
    if (!ok) {
        std::cout << "ПРОВАЛ: в списке остались прежние системные резолверы\n";
        zae::core::macdns::restore();
        return 1;
    }
    std::cout << "  прежние резолверы в список не попали\n";

    // После снятия туннеля система обязана снова разрешать имена: машина
    // не должна остаться без рабочего DNS.
    if (!zae::core::macdns::restore(&error)) {
        std::cout << "ПРОВАЛ: восстановить DNS не удалось: " << error << '\n';
        return 1;
    }

    const auto restored = zae::core::macdns::effectiveServers();
    if (restored != originalService) {
        std::cout << "ПРОВАЛ: после восстановления ручные адреса не те же, что были\n";
        return 1;
    }

    const bool resolves = zae::helper::resolvesHostname("example.com", 15);
    if (!resolves) {
        std::cout << "  ПРОВАЛ: после восстановления система не разрешает имена\n";
    } else {
        std::cout << "  после восстановления система разрешает имена\n";
    }

    std::cout << (resolves ? "Проверка утечек DNS пройдена\n"
                           : "Проверка утечек DNS пройдена частично\n");
    return resolves ? 0 : 1;
}

/// Текстовое имя состояния сессии для вывода клиента.
const char* sessionStateText(zae::ipc::SessionStateKind state) {
    switch (state) {
        case zae::ipc::SessionStateKind::Connecting:
            return "подключение";
        case zae::ipc::SessionStateKind::Connected:
            return "подключено";
        case zae::ipc::SessionStateKind::Disconnecting:
            return "отключение";
        case zae::ipc::SessionStateKind::Error:
            return "ошибка";
        case zae::ipc::SessionStateKind::Disconnected:
        default:
            return "отключено";
    }
}

/// Соединяет значения списка через запятую.
std::string joinValues(const std::vector<std::string>& values) {
    std::string result;
    for (const auto& value : values) {
        if (!result.empty()) {
            result += ',';
        }
        result += value;
    }
    return result;
}

/// Выводит сведения о сессии в виде «поле=значение».
///
/// Формат разбирается скриптами проверки, поэтому он устойчив:
/// каждое поле на своей строке, значения без пробелов.
void printSession(const zae::ipc::SessionInfo& session) {
    std::cout << "session=" << session.id << '\n';
    std::cout << "profile=" << session.profileId << '\n';
    std::cout << "state=" << sessionStateText(session.state) << '\n';
    std::cout << "bytesIn=" << session.bytesIn << '\n';
    std::cout << "bytesOut=" << session.bytesOut << '\n';
    // Сведения о туннеле: по имени интерфейса и адресам проверки понимают,
    // какой именно туннель поднят приложением.
    std::cout << "tunnelInterface=" << session.tunnel.interfaceName << '\n';
    std::cout << "tunnelDnsState=" << session.tunnel.dnsState << '\n';
    std::cout << "tunnelDnsServers=" << joinValues(session.tunnel.dnsServers) << '\n';
    std::cout << "tunnelAddresses=" << joinValues(session.tunnel.addresses) << '\n';
    std::cout << "tunnelRoutes=" << joinValues(session.tunnel.routes) << '\n';
    std::cout << "tunnelMtu=" << session.tunnel.mtu << '\n';
}

/// Режим клиента защищённого IPC: обмен с помощником от имени
/// обычного пользователя.
///
/// Существует не только для приложения, но и для проверки: сквозной
/// сценарий должен убедиться, что подключение действительно идёт через
/// защищённый канал, а не в обход него.
int runIpcClient(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "Укажите команду: list, connect, state, stop или ping\n";
        return 1;
    }

    const std::string action = argv[2];

    zae::ipc::IpcClientConfig config;
    config.clientName = "zae-cli";

    std::string profilePath;
    std::string sessionId;
    std::string username;
    std::string password;
    bool credentialsValid = false;

    for (int i = 3; i < argc; ++i) {
        const std::string argument = argv[i];
        if (argument == "--socket" && i + 1 < argc) {
            config.socketPath = argv[++i];
        } else if (argument == "--user" && i + 1 < argc) {
            username = argv[++i];
            credentialsValid = true;
        } else if (argument == "--pass" && i + 1 < argc) {
            password = argv[++i];
            credentialsValid = true;
        } else if (argument.rfind("--", 0) == 0) {
            std::cerr << "Неизвестный параметр: " << argument << '\n';
            return 1;
        } else if (profilePath.empty() && action == "connect") {
            profilePath = argument;
        } else if (sessionId.empty()) {
            sessionId = argument;
        }
    }

    zae::ipc::IpcClient client(config);
    zae::ipc::IpcError error;
    if (!client.connect(error)) {
        std::cerr << "Не удалось подключиться к помощнику: " << error.message << '\n';
        return 1;
    }

    if (action == "ping") {
        if (!client.ping(error)) {
            std::cerr << "Помощник не отвечает: " << error.message << '\n';
            return 1;
        }
        std::cout << "helper=отвечает version=" << client.serverVersion() << '\n';
        return 0;
    }

    if (action == "list") {
        std::vector<zae::ipc::SessionInfo> sessions;
        if (!client.listSessions(sessions, error)) {
            std::cerr << "Не удалось получить список сессий: " << error.message << '\n';
            return 1;
        }
        for (const auto& session : sessions) {
            printSession(session);
            std::cout << "--\n";
        }
        std::cout << "sessions=" << sessions.size() << '\n';
        return 0;
    }

    if (action == "connect") {
        if (profilePath.empty()) {
            std::cerr << "Укажите путь к профилю .ovpn\n";
            return 1;
        }
        std::ifstream file(profilePath);
        if (!file) {
            std::cerr << "Не удалось прочитать профиль: " << profilePath << '\n';
            return 1;
        }
        const std::string content((std::istreambuf_iterator<char>(file)),
                                  std::istreambuf_iterator<char>());

        zae::ipc::ConnectRequest request;
        request.profileId = profilePath;
        request.config = content;
        if (credentialsValid) {
            request.username = username;
            request.password = password;
        }

        std::string newSessionId;
        if (!client.connectSession(request, newSessionId, error)) {
            std::cerr << "Подключение отклонено: " << error.message << '\n';
            return 1;
        }
        std::cout << "session=" << newSessionId << '\n';
        return 0;
    }

    if (action == "state") {
        if (sessionId.empty()) {
            std::cerr << "Укажите идентификатор сессии\n";
            return 1;
        }
        zae::ipc::SessionInfo session;
        if (!client.sessionState(sessionId, session, error)) {
            std::cerr << "Не удалось получить состояние: " << error.message << '\n';
            return 1;
        }
        printSession(session);
        return 0;
    }

    if (action == "stop") {
        if (sessionId.empty()) {
            std::cerr << "Укажите идентификатор сессии\n";
            return 1;
        }
        if (!client.disconnectSession(sessionId, error)) {
            std::cerr << "Не удалось остановить сессию: " << error.message << '\n';
            return 1;
        }
        std::cout << "session=" << sessionId << " state=отключение\n";
        return 0;
    }

    std::cerr << "Неизвестная команда: " << action << '\n';
    return 1;
}

int main(int argc, char** argv) {
    if (argc < 2) {
        printUsage();
        return 1;
    }

    const std::string command = argv[1];

    if (command == "--version") {
        std::cout << "zae-helper 0.1.0\n";
        return 0;
    }

    if (command == "--serve") {
        // Режим службы: помощник слушает сокет и обслуживает команды
        // приложения по защищённому IPC-протоколу версии 1.
        return zae::helper::runIpcService(argc, argv);
    }

    if (command == "--daemon") {
        // Режим LaunchDaemon. Исторически помощник только подтверждал
        // запуск; теперь это полноценная служба с IPC-сервером: тот же
        // режим, что и --serve.
        return zae::helper::runIpcService(argc, argv);
    }

    if (command == "--allowed-directives") {
        for (const auto& directive : zae::core::allowedDirectives()) {
            std::cout << directive << '\n';
        }
        return 0;
    }

    if (command == "--network-state") {
        printNetworkState();
        return 0;
    }

    if (command == "--dns-state") {
        printDnsState();
        return 0;
    }

    if (command == "--dns-selftest") {
        const int result = runDnsSelfTest();
        if (result != 0) {
            return result;
        }
        return runDnsFallbackTest();
    }

    if (command == "--dns-damage-test") {
        return runDnsDamageTest();
    }

    if (command == "--dns-fallback-test") {
        return runDnsFallbackTest();
    }

    if (command == "--dns-idle-check") {
        // Проверка отсутствия вмешательства: ZAE запущена, туннеля нет.
        // Настройки DNS в такой ситуации меняться не должны: система DNS
        // может принадлежать другому клиенту OpenVPN.
        //
        // Команда вызывает ту же проверку работоспособности, что и снятие
        // туннеля, и сообщает, изменилось ли что-нибудь.
        const auto before = zae::core::macdns::effectiveServers();
        std::string error;
        const bool functional = zae::core::macdns::ensureFunctional(&error);
        const auto after = zae::core::macdns::effectiveServers();

        std::cout << "functional: " << (functional ? "yes" : "no") << '\n';
        std::cout << "error: " << error << '\n';
        std::cout << "servers-before:";
        for (const auto &server : before) {
            std::cout << ' ' << server;
        }
        std::cout << '\n';
        std::cout << "servers-after:";
        for (const auto &server : after) {
            std::cout << ' ' << server;
        }
        std::cout << '\n';
        std::cout << "ownership: " << zae::core::macdns::ownershipState() << '\n';
        std::cout << "foreign-artifacts: "
                  << (zae::core::macdns::upstreamArtifactsPresent() ? "yes" : "no") << '\n';
        return 0;
    }

    if (command == "--dns-ownership") {
        // Диагностика: кто управляет конфигурацией DNS primary-сервиса.
        // Команда только читает состояние и ничего не изменяет.
        std::cout << "ownership: " << zae::core::macdns::ownershipState() << '\n';
        std::cout << "foreign-artifacts: "
                  << (zae::core::macdns::upstreamArtifactsPresent() ? "yes" : "no") << '\n';
        std::cout << "applied-by-zae: " << (zae::core::macdns::isApplied() ? "yes" : "no") << '\n';
    std::cout << "conflict: "
              << (zae::core::macdns::conflictDetected() ? "yes" : "no") << '\n';
        return 0;
    }

    if (command == "--dns-store-write") {
        // Диагностическая команда: запись адресов DNS через динамическое
        // хранилище настроек. Путь не требует блокировки SystemConfiguration
        // и сохраняет служебные ключи других клиентов OpenVPN.
        std::vector<std::string> servers(argv + 2, argv + argc);
        std::string error;
        if (!zae::core::macdns::writeSystemServersViaStore(servers, &error)) {
            std::cerr << "Не удалось записать адреса DNS: " << error << '\n';
            return 1;
        }
        std::cout << "Адреса записаны через динамическое хранилище:";
        for (const auto &server : servers) {
            std::cout << ' ' << server;
        }
        std::cout << '\n';
        return 0;
    }

    if (command == "--dns-apply") {
        // Применение адресов DNS по правилам ZAE: если слот DNS держит
        // другой клиент OpenVPN, адреса не применяются, и команда завершается
        // с ошибкой. Это ожидаемое поведение, а не поломка.
        const std::vector<std::string> servers(argv + 2, argv + argc);
        std::string error;
        if (!zae::core::macdns::applyServers(servers, &error)) {
            std::cerr << "Адреса DNS не применены: " << error << '\n';
            return 2;
        }
        std::cout << "Адреса DNS применены:";
        for (const auto& server : servers) {
            std::cout << ' ' << server;
        }
        std::cout << '\n';
        return 0;
    }

    if (command == "--dns-write") {
        // Диагностическая команда: записывает адреса DNS в конфигурацию
        // primary-сервиса тем же путём, что и рабочий код ZAE.
        const std::vector<std::string> servers(argv + 2, argv + argc);
        std::string error;
        if (!zae::core::macdns::writeSystemServers(servers, &error)) {
            std::cerr << "Не удалось записать адреса DNS: " << error << '\n';
            return 1;
        }
        std::cout << "Адреса DNS записаны:";
        for (const auto& server : servers) {
            std::cout << ' ' << server;
        }
        std::cout << '\n';
        return 0;
    }

    if (command == "--ipc") {
        return runIpcClient(argc, argv);
    }

    if (command == "--restore-dns") {
        // Возврат системного DNS к исходному состоянию после аварийного
        // завершения процесса. В рабочем режиме это делает launchd при
        // перезапуске помощника.
        if (!zae::core::macdns::restoreFromStateFile()) {
            std::cout << "Настройки DNS не менялись, восстановление не требуется\n";
            return 0;
        }
        std::cout << "Настройки DNS восстановлены\n";
        return 0;
    }

    if (command == "--killswitch-reset") {
        // Снятие правил сетевой защиты и удаление файла состояния.
        // Вызывается установщиком при удалении помощника: оставшиеся
        // правила заблокировали бы трафик пользователя.
        zae::core::macpf::KillSwitch killSwitch(
            std::make_shared<zae::core::macpf::PfctlBackend>());
        killSwitch.reset("сброс по команде оператора");

        std::string error;
        if (!killSwitch.apply(&error)) {
            std::cerr << "Не удалось снять правила сетевой защиты: " << error << '\n';
            return 1;
        }
        std::cout << "Правила сетевой защиты сняты\n";
        return 0;
    }

    if (command == "--dns-set") {
        if (argc < 4) {
            std::cerr << "Укажите зону (setup или state) и адрес DNS-сервера\n";
            return 1;
        }
        const std::string zone = argv[2];
        const std::string address = argv[3];
        if (!zae::helper::applyDnsServers(zone, address)) {
            std::cerr << "Не удалось записать DNS-сервер " << address << " в зону " << zone << '\n';
            return 1;
        }
        std::cout << "DNS-сервер " << address << " записан в зону " << zone << '\n';
        return 0;
    }

    if (command == "--check-config") {
        if (argc < 3) {
            std::cerr << "Укажите путь к конфигурации\n";
            return 1;
        }

        bool ok = false;
        const auto contents = readFile(argv[2], ok);
        if (!ok) {
            std::cerr << "Не удалось открыть файл: " << argv[2] << '\n';
            return 1;
        }

        const auto result = zae::core::validateConfig(contents);
        if (!result.valid) {
            std::cerr << result.error << '\n';
            return 1;
        }

        std::cout << "Конфигурация корректна\n";
        return 0;
    }

    if (command == "--connect") {
        if (argc < 3) {
            std::cerr << "Укажите путь к конфигурации\n";
            return 1;
        }

        // Перед подключением возвращаем системный DNS к исходному состоянию:
        // прошлый процесс мог быть завершён аварийно.
        restoreStaleDnsState();

        std::vector<std::string> profiles;
        for (int i = 2; i < argc; ++i) {
            const std::string arg = argv[i];
            if (arg == "--user" && i + 1 < argc) {
                g_credentials.username = argv[++i];
                g_credentials.valid = true;
            } else if (arg == "--pass" && i + 1 < argc) {
                g_credentials.password = argv[++i];
                g_credentials.valid = true;
            } else if (arg == "--response" && i + 1 < argc) {
                g_challengeResponse = argv[++i];
                g_challengeResponseValid = true;
            } else if (arg.rfind("--", 0) == 0) {
                std::cerr << "Неизвестный параметр: " << arg << '\n';
                return 1;
            } else {
                profiles.push_back(arg);
            }
        }

        if (profiles.empty()) {
            std::cerr << "Укажите путь к конфигурации\n";
            return 1;
        }

        std::signal(SIGINT, handleSignal);
        std::signal(SIGTERM, handleSignal);

        zae::core::SessionManager manager;
        std::mutex outputMutex;

        int started = 0;
        for (const auto& profile : profiles) {
            if (connectProfile(manager, profile, outputMutex)) {
                ++started;
            } else {
                std::cerr << "Сессия для " << profile << " не запущена\n";
            }
        }

        if (started == 0) {
            return 1;
        }

        std::cout << "Ожидание сигнала завершения (Ctrl-C)\n";
        std::thread commandThread(runCommandLoop, std::ref(manager), std::ref(outputMutex));
        int summaryCounter = 0;
        while (!g_interrupted.load()) {
            // Повторная передача учётных данных: сервер мог отвергнуть
            // предыдущую пару и запросить ввод снова.
            if (g_credentials.valid) {
                for (const auto& [id, flag] : g_authFlags) {
                    if (!flag->exchange(false)) {
                        continue;
                    }
                    auto session = manager.session(id);
                    if (session) {
                        session->provideCredentials(g_credentials.username, g_credentials.password);
                    }
                }
            }
            // Ответ на текстовый challenge: уходит по control-каналу.
            if (g_challengeResponseValid) {
                for (const auto& [id, flag] : g_challengeFlags) {
                    if (!flag->exchange(false)) {
                        continue;
                    }
                    auto session = manager.session(id);
                    if (session) {
                        session->provideChallengeResponse(g_challengeResponse);
                    }
                }
            }
            // Сводка по всем сессиям: показывает независимость состояний и
            // счётчиков параллельных соединений.
            if (++summaryCounter >= 25) {
                summaryCounter = 0;
                std::lock_guard<std::mutex> lock(outputMutex);
                std::cout << "--- сводка ---" << '\n';
                for (const auto& [sessionId, session] : manager.sessions()) {
                    const auto stats = session->stats();
                    std::cout << "[" << sessionId << "] состояние="
                              << static_cast<int>(session->state())
                              << " в=" << stats.bytesIn << " out=" << stats.bytesOut << '\n';
                }
                std::cout.flush();
            }

            std::this_thread::sleep_for(std::chrono::milliseconds(200));
        }

        std::cout << "Остановка сессий\n";
        manager.stopAll();

        // Поток чтения команд завершается по флагу прерывания.
        g_interrupted.store(true);
        commandThread.join();

        // После остановки маршрут по умолчанию должен вернуться к исходному.
        std::cout << "Состояние сети после отключения:\n";
        printNetworkState();

        return 0;
    }

    printUsage();
    return 1;
}
