// Управление системным DNS на macOS через конфигурацию сетевого сервиса.
//
// Подробности в native/core/include/zae/core/mac_dns.hpp.
//
// Механизм записи — тот же, что у `networksetup -setdnsservers`: адреса
// кладутся в конфигурацию DNS-протокола primary-сетевого сервиса, и система
// применяет их сразу. В отличие от записи в динамическое хранилище
// (`Setup:/Network/Service/<uuid>/DNS`), которую macOS 27 откатывает,
// изменение конфигурации сервиса остаётся действующим.
//
// Файл не включает заголовки ядра OpenVPN 3: он собирается в отдельную
// единицу трансляции, где макросы логирования ядра не определены.

#include "zae/core/mac_dns.hpp"

#ifdef __APPLE__

#include <SystemConfiguration/SystemConfiguration.h>
#include <CoreFoundation/CoreFoundation.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <mutex>
#include <sstream>
#include <thread>

namespace zae::core {
namespace macdns {

namespace {

/// Исходные настройки DNS одного сетевого сервиса.
struct SavedService {
    std::string id;
    std::string name;
    std::vector<std::string> servers;
};

/// Сохранённые исходные настройки DNS.
struct SavedState {
    bool valid = false;

    /// Сервис, в конфигурацию которого ZAE записал адреса DNS.
    SavedService current;

    /// Сервисы, конфигурация которых была изменена раньше.
    ///
    /// Сеть может переключиться (Wi-Fi → Ethernet), и тогда адреса туннеля
    /// переносятся на новый primary-сервис. Прежние сервисы тоже нужно
    /// вернуть к исходному состоянию при разрыве.
    std::vector<SavedService> previous;

    /// Резолверы, которые система использовала до изменения.
    ///
    /// Нужны как запасные: если резолвер туннеля недоступен, система
    /// продолжит разрешать имена через них.
    std::vector<std::string> fallbackServers;

    /// Адреса, которые мы записали в конфигурацию сервиса.
    std::vector<std::string> appliedServers;
};

std::mutex g_mutex;
SavedState g_saved;

/// Путь к файлу состояния: в нём переживают исходные настройки DNS.
std::string g_stateFilePath = "/var/run/zae/dns-state";

/// Резервные резолверы, которые сейчас действуют в системе.
std::vector<std::string> g_fallbackServers;

/// Флаг остановки сторожевого потока.
std::atomic<bool> g_watchdogStop{true};

/// Сторожевой поток: следит, чтобы настройки DNS не были сброшены системой.
std::thread g_watchdog;

/// Печатает сообщение модуля в журнал помощника.
void logInfo(const std::string &message)
{
    std::cerr << "ZaeMacDNS: " << message << std::endl;
}

/// Печатает предупреждение модуля в журнал помощника.
void logWarning(const std::string &message)
{
    std::cerr << "ZaeMacDNS: ВНИМАНИЕ: " << message << std::endl;
}

/// Собирает список адресов в читаемый вид.
std::string describeServers(const std::vector<std::string> &servers)
{
    std::string result;
    for (const auto &server : servers)
    {
        if (!result.empty())
            result += ' ';
        result += server;
    }
    return result.empty() ? std::string("нет") : result;
}

/// Преобразует CFString в std::string.
std::string toStdString(CFStringRef value);

/// Создаёт CFString из строки std::string.
CFStringRef cfString(const std::string &value);

/// UUID primary-сетевого сервиса (тот, через который идёт весь трафик).
std::string primaryServiceId();

/// Описание сетевого сервиса: имя и адреса DNS.
struct ServiceInfo {
    bool valid = false;
    std::string name;
    std::vector<std::string> servers;
};

/// Читает описание сетевого сервиса.
ServiceInfo readService(const std::string &serviceId);

/// Записывает адреса DNS в конфигурацию сервиса.
///
/// Служебные ключи, оставленные другими клиентами, сохраняются: удалять
/// их — значит вмешиваться в чужое состояние.
bool writeServers(const std::string &serviceId,
                  const std::vector<std::string> &servers,
                  std::string *error);

/// Записывает адреса DNS через динамическое хранилище настроек.
///
/// Путь не требует блокировки SystemConfiguration, поэтому работает, даже
/// когда настройки заняты другим процессом. Требует прав root.
///
/// Служебные ключи, оставленные другими клиентами, сохраняются: словарь
/// переписывается целиком, но без изменения чужих значений.
bool writeServersViaStore(const std::string &serviceId,
                          const std::vector<std::string> &servers,
                          std::string *error);

/// Снимает копию словаря настроек DNS primary-сервиса.
CFDictionaryRef copySetupDnsDict(const std::string &serviceId);

/// Сообщает системе, что настройки сети изменились.
void notifyNetworkReconfiguration();

/// true, если ключ — служебный ключ постороннего клиента OpenVPN.
bool isForeignArtifactKey(CFStringRef key);

/// true, если посторонний клиент OpenVPN прямо сейчас управляет DNS.
bool foreignClientOwnsDns();

/// true, если в системе есть служебные ключи штатного механизма ядра.
bool hasUpstreamArtifacts();

/// Читает ручные адреса DNS из зоны Setup.
std::vector<std::string> readSetupServers(const std::string &serviceId);

/// Исходные адреса DNS, сохранённые посторонним клиентом OpenVPN.
std::vector<std::string> foreignOriginalServers();

/// Адреса DNS, которые система применяет прямо сейчас.
std::vector<std::string> effectiveDnsServersImpl();

/// Возвращает служебные ключи других клиентов OpenVPN на место.
bool reinjectForeignKeys(const std::string &serviceId,
                         CFDictionaryRef snapshot,
                         const std::vector<std::string> &servers);

/// Записывает адреса DNS подходящим способом и проверяет результат.
///
/// Пути пробуются по порядку: конфигурация сервиса через
/// SystemConfiguration, динамическое хранилище настроек, утилита
/// networksetup. Последний путь применяется только если в системе нет
/// служебных ключей других клиентов OpenVPN: утилита их удаляет.
bool writeServersLocked(const std::string &serviceId,
                        const std::string &serviceName,
                        const std::vector<std::string> &servers,
                        std::string *error);

/// Признак того, что слот DNS забрал другой клиент OpenVPN.
///
/// Другой клиент OpenVPN (например, OpenVPN Connect) держит в слоте DNS
/// собственную конфигурацию и возвращает её при любом внешнем изменении:
/// это делает штатный сторожевой механизм ядра OpenVPN 3. Бороться с ним
/// нельзя — получится непрерывное переключение DNS между двумя клиентами.
/// ZAE в такой ситуации уступает слот и сообщает об этом.
bool g_conflict = false;

/// Сбрасывает кэш DNS, чтобы новая конфигурация вступила в силу сразу.
void flushDnsCache();

/// Сохраняет состояние DNS в файл (для восстановления после сбоя).
void saveStateFile(const SavedState &state);

/// Запускает сторожевой поток, следящий за настройками DNS.
void startWatchdog();

/// Ждёт, пока в зоне Setup появятся нужные адреса.
bool waitForServers(const std::string &serviceId,
                    const std::vector<std::string> &servers,
                    int timeoutMs);

/// Записывает адреса DNS и проверяет, что система их приняла.
///
/// Возвращает false, если слот DNS занят другим клиентом OpenVPN: в этом
/// случае адреса не применяются, и бороться за слот бессмысленно.
/// Признак занятого слота выставляется в g_conflict.
bool writeAndVerify(const std::string &serviceId,
                    const std::string &serviceName,
                    const std::vector<std::string> &servers,
                    std::string *error)
{
    std::string writeError;
    if (!writeServersLocked(serviceId, serviceName, servers, &writeError))
    {
        if (error)
            *error = writeError;
        return false;
    }

    flushDnsCache();
    g_saved.appliedServers = servers;
    saveStateFile(g_saved);

    // Другой клиент OpenVPN возвращает свои адреса в течение секунды
    // после записи: слот DNS общий, и он принадлежит ему. Если адреса ZAE
    // не удержались, бороться нельзя — ZAE уступает слот и сообщает об
    // этом. Туннель при этом работает, а DNS запросы уходят системному
    // резолверу.
    if (!waitForServers(serviceId, servers, 1500))
    {
        g_conflict = true;
        logWarning("настройки DNS изменены другим клиентом OpenVPN — "
                   "адреса DNS не применяются системно");
        if (error)
            *error = "слот DNS занят другим клиентом OpenVPN";
        return false;
    }

    // Настройки применены и удержались: слот принадлежит ZAE.
    g_conflict = false;
    startWatchdog();
    logInfo("применение DNS выполнено: " + describeServers(servers));
    return true;
}

/// Резолверы, которые система применяет прямо сейчас.
///
/// Собираются из двух слоёв настроек сервиса: конфигурации (Setup) и
/// применённого состояния (State). В конфигурации лежат ручные адреса,
/// в состоянии — адреса, полученные по DHCP. Нужны как запасные на случай,
/// если резолвер туннеля перестанет отвечать.
std::vector<std::string> effectiveResolvers()
{
    std::vector<std::string> result;

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return result;

    const std::string serviceId = primaryServiceId();
    if (!serviceId.empty())
    {
        // Сначала состояние сервиса: там лежат адреса, полученные по DHCP.
        // Затем конфигурация: там лежат ручные адреса. Порядок важен —
        // первым должен идти тот адрес, который система применяет сама.
        const char *zones[] = {"State:/Network/Service/", "Setup:/Network/Service/"};
        for (const char *zone : zones)
        {
            const std::string key = std::string(zone) + serviceId + "/DNS";
            CFTypeRef value = SCDynamicStoreCopyValue(store, cfString(key));
            if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
            {
                CFTypeRef addresses = CFDictionaryGetValue((CFDictionaryRef)value, CFSTR("ServerAddresses"));
                if (addresses && CFGetTypeID(addresses) == CFArrayGetTypeID())
                {
                    CFArrayRef array = (CFArrayRef)addresses;
                    for (CFIndex i = 0; i < CFArrayGetCount(array); ++i)
                    {
                        CFTypeRef item = CFArrayGetValueAtIndex(array, i);
                        if (item && CFGetTypeID(item) == CFStringGetTypeID())
                        {
                            const std::string address = toStdString((CFStringRef)item);
                            if (!address.empty()
                                && std::find(result.begin(), result.end(), address) == result.end())
                                result.push_back(address);
                        }
                    }
                }
            }
            if (value)
                CFRelease(value);
        }
    }

    if (result.empty())
    {
        // Запасной источник — глобальный слой настроек.
        CFTypeRef value = SCDynamicStoreCopyValue(store, CFSTR("State:/Network/Global/IPv4"));
        if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
        {
            CFTypeRef dns = CFDictionaryGetValue((CFDictionaryRef)value, CFSTR("DNS"));
            if (dns && CFGetTypeID(dns) == CFDictionaryGetTypeID())
            {
                CFTypeRef addresses = CFDictionaryGetValue((CFDictionaryRef)dns, CFSTR("ServerAddresses"));
                if (addresses && CFGetTypeID(addresses) == CFArrayGetTypeID())
                {
                    CFArrayRef array = (CFArrayRef)addresses;
                    for (CFIndex i = 0; i < CFArrayGetCount(array); ++i)
                    {
                        CFTypeRef item = CFArrayGetValueAtIndex(array, i);
                        if (item && CFGetTypeID(item) == CFStringGetTypeID())
                            result.push_back(toStdString((CFStringRef)item));
                    }
                }
            }
        }
        if (value)
            CFRelease(value);
    }
    CFRelease(store);
    return result;
}

/// Проверяет, что система действительно разрешает доменное имя.
///
/// Настройки DNS могут выглядеть корректно, но не работать: адрес может
/// быть недостижим или устаревшим. Поэтому работоспособность проверяется
/// фактическим запросом, а не чтением настроек.
bool systemResolves(const std::string &hostname = "example.com")
{
    std::FILE *pipe = ::popen(("dscacheutil -q host -a name " + hostname).c_str(), "r");
    if (!pipe)
        return false;

    bool found = false;
    char buffer[512];
    while (std::fgets(buffer, sizeof(buffer), pipe) != nullptr)
    {
        const std::string line = buffer;
        if (line.rfind("ip_address:", 0) == 0 || line.rfind("ipv6_address:", 0) == 0)
        {
            found = true;
            break;
        }
    }
    ::pclose(pipe);
    return found;
}

/// Сравнивает два списка адресов без учёта порядка.
bool sameServers(const std::vector<std::string> &left, const std::vector<std::string> &right)
{
    if (left.size() != right.size())
        return false;
    for (const auto &server : left)
    {
        if (std::find(right.begin(), right.end(), server) == right.end())
            return false;
    }
    return true;
}

/// Кто управляет конфигурацией DNS сервиса.
enum class Ownership
{
    /// Ручные адреса записаны ZAE.
    Ours,
    /// Ручные адреса отсутствуют: конфигурацию никто не держит.
    Reset,
    /// Ручные адреса записаны другим клиентом.
    Foreign,
};

/// Определяет владельца конфигурации DNS сервиса.
///
/// Отсутствие ручных адресов означает, что сервис получает DNS по DHCP либо
/// что конфигурацию сбросила система. Чужих адресов в этом случае нет,
/// поэтому ZAE может вернуть свои настройки.
///
/// Адреса, отличные от записанных ZAE, принадлежат другому клиенту: их
/// нельзя ни переписывать, ни восстанавливать поверх них.
Ownership ownershipOf(const std::string &serviceId, const std::vector<std::string> &applied)
{
    const std::vector<std::string> current = readService(serviceId).servers;
    if (current.empty())
        return Ownership::Reset;
    if (sameServers(current, applied))
        return Ownership::Ours;
    return Ownership::Foreign;
}

/// Проверяет, есть ли в системе служебные ключи штатного механизма ядра.
///
/// Возвращает исходные адреса DNS, сохранённые другим клиентом OpenVPN.
///
/// Штатный механизм ядра сохраняет прежние адреса под ключом
/// «<имя-клиента>OrigServerAddresses» рядом со своими: он подставляет свои
/// адреса, а прежние сохраняет, чтобы вернуть их при отключении. Пустой
/// список означает, что ключа нет или в нём записано «удалить значение».
std::vector<std::string> foreignOriginalServers()
{
    std::vector<std::string> servers;

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return servers;

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return servers;

    CFStringRef cfKey = cfString("Setup:/Network/Service/" + serviceId + "/DNS");
    CFTypeRef value = SCDynamicStoreCopyValue(store, cfKey);
    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        CFTypeRef original = CFDictionaryGetValue((CFDictionaryRef)value,
                                                  CFSTR("OpenVPNConnectOrigServerAddresses"));
        if (original && CFGetTypeID(original) == CFArrayGetTypeID())
        {
            CFArrayRef array = (CFArrayRef)original;
            for (CFIndex i = 0; i < CFArrayGetCount(array); ++i)
            {
                CFTypeRef item = CFArrayGetValueAtIndex(array, i);
                if (item && CFGetTypeID(item) == CFStringGetTypeID())
                {
                    const std::string address = toStdString((CFStringRef)item);
                    if (!address.empty())
                        servers.push_back(address);
                }
            }
        }
    }
    if (value)
        CFRelease(value);
    CFRelease(cfKey);
    CFRelease(store);
    return servers;
}

/// true, если слот DNS принадлежит постороннему клиенту OpenVPN.
///
/// Признак — служебные ключи «<имя-клиента>Orig*» в зоне Setup сервиса.
/// Штатный механизм ядра OpenVPN 3 создаёт их в момент, когда подставляет
/// свои адреса DNS, и удаляет при отключении, восстанавливая исходные
/// значения. То есть пока ключи на месте, слот держит посторонний клиент.
///
/// Сравнивать текущие адреса с сохранёнными исходными нельзя: посторонний
/// клиент часто присылает тот же адрес, что и домашний маршрутизатор
/// (например, 192.168.255.1 у обоих), и тогда сравнение скажет «слот
/// свободен», хотя клиент подставил свои адреса и вернёт их через
/// секунду. Признак по ключам в такой ситуации верен.
///
/// Исключение — случай, когда слот уже наш: адреса ZAE применены и держатся,
/// а ключи остались лишь потому, что запись ZAE их сохранила.
bool foreignClientOwnsDns()
{
    if (!hasUpstreamArtifacts())
        return false;

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return false;

    // Слот уже наш: адреса ZAE на месте — посторонний клиент сюда не
    // вернётся, пока ZAE их держит.
    if (g_saved.valid && ownershipOf(serviceId, g_saved.appliedServers) == Ownership::Ours)
        return false;

    return true;
}

/// true, если ключ — служебный ключ постороннего клиента OpenVPN.
///
///
/// Штатный механизм ядра OpenVPN 3 сохраняет прежние настройки рядом со
/// своими, добавляя к имени ключа префикс «<имя-клиента>Orig». Имя клиента
/// у всех разное: «OpenVPNConnect» у OpenVPN Connect, другое — у прочих.
/// Поэтому распознавание идёт по общей части: ключ заканчивается на
/// «Orig» + имя настройки.
///
/// Такие ключи удалять нельзя: это состояние чужого приложения.
bool isForeignArtifactKey(CFStringRef key)
{
    static const char *suffixes[] = {
        "OrigServerAddresses",
        "OrigSearchDomains",
        "OrigSearchOrder",
    };

    for (const char *suffix : suffixes)
    {
        const CFStringRef cfSuffix = CFStringCreateWithCString(
            kCFAllocatorDefault, suffix, kCFStringEncodingUTF8);
        if (!cfSuffix)
            continue;
        const bool matched = CFStringHasSuffix(key, cfSuffix);
        CFRelease(cfSuffix);
        if (matched)
            return true;
    }
    return false;
}

bool hasUpstreamArtifacts()
{
    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return false;

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return false;

    const std::string key = "Setup:/Network/Service/" + serviceId + "/DNS";
    CFStringRef cfKey = cfString(key);
    CFTypeRef value = SCDynamicStoreCopyValue(store, cfKey);
    bool present = false;
    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        const CFIndex count = CFDictionaryGetCount((CFDictionaryRef)value);
        if (count > 0)
        {
            const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            if (keys)
            {
                CFDictionaryGetKeysAndValues((CFDictionaryRef)value, keys, nullptr);
                for (CFIndex i = 0; i < count; ++i)
                {
                    if (CFGetTypeID(keys[i]) == CFStringGetTypeID()
                        && isForeignArtifactKey((CFStringRef)keys[i]))
                    {
                        present = true;
                        break;
                    }
                }
            }
            std::free(keys);
        }
    }
    if (value)
        CFRelease(value);
    CFRelease(cfKey);
    CFRelease(store);
    return present;
}

/// Записывает адреса DNS через утилиту networksetup.
///
/// Используется как запасной путь: утилита работает и без блокировки
/// настроек SystemConfiguration, но требует членства в группе admin.
bool writeServersViaNetworksetup(const std::string &serviceName,
                                 const std::vector<std::string> &servers,
                                 std::string *error);

/// Сбрасывает кэш DNS, чтобы новая конфигурация вступила в силу сразу.
void flushDnsCache();

/// Останавливает сторожевой поток.
void stopWatchdog(){
    g_watchdogStop.store(true);
    if (g_watchdog.joinable())
        g_watchdog.join();
}

/// Сторожевой поток: следит за тем, чтобы настройки DNS оставались
/// применёнными.
///
/// Система и другие приложения могут сбросить ручные адреса DNS сервиса
/// (например, при переключении сети). Поток периодически сверяет текущую
/// конфигурацию с применённой и восстанавливает её, если она изменилась.
void startWatchdog()
{
    stopWatchdog();
    g_watchdogStop.store(false);
    g_watchdog = std::thread([] {
        while (!g_watchdogStop.load())
        {
            std::this_thread::sleep_for(std::chrono::seconds(10));
            if (g_watchdogStop.load())
                break;

            try {
                std::vector<std::string> desired;
                std::string serviceId;
                std::string serviceName;
                {
                    std::lock_guard<std::mutex> lock(g_mutex);
                    if (!g_saved.valid)
                        break;
                    desired = g_saved.appliedServers;
                    serviceId = g_saved.current.id;
                    serviceName = g_saved.current.name;
                }
                if (desired.empty())
                    continue;

                // Сеть могла переключиться (Wi-Fi → Ethernet): тогда адреса
                // туннеля нужно перенести на новый primary-сервис, иначе DNS
                // останется на отключённом интерфейсе.
                const std::string primary = primaryServiceId();
                if (!primary.empty() && primary != serviceId)
                {
                    const ServiceInfo info = readService(primary);
                    if (info.valid)
                    {
                        std::lock_guard<std::mutex> lock(g_mutex);
                        // Прежний сервис тоже был изменён — его настройки нужно
                        // вернуть при разрыве.
                        g_saved.previous.push_back(g_saved.current);
                        g_saved.current = SavedService{primary, info.name, info.servers};
                        serviceId = primary;
                        serviceName = info.name;
                    }
                }

                const Ownership ownership = ownershipOf(serviceId, desired);
                if (ownership == Ownership::Foreign)
                {
                    // Конфигурацию забрал другой клиент: бороться за неё нельзя.
                    g_conflict = true;
                    logInfo("настройки DNS изменены другим клиентом — сторожевой поток остановлен");
                    break;
                }
                if (ownership == Ownership::Ours)
                    continue;

                // Система сбросила конфигурацию сервиса: возвращаем адреса.
                logWarning("настройки DNS были сброшены системой, восстанавливаю");
                std::string error;
                const bool ok = writeServersLocked(serviceId, serviceName, desired, &error);
                if (ok)
                {
                    flushDnsCache();
                    logInfo("настройки DNS восстановлены сторожевым потоком");
                }
                else
                {
                    logWarning("не удалось восстановить настройки DNS: " + error);
                }
            } catch (const std::exception& e) {
                // Сторожевой поток не имеет права уносить процесс: иначе
                // ошибка в одном цикле проверки погасила бы помощник вместе
                // со сторожевым механизмом DNS.
                logWarning("сторожевой поток прерван ошибкой: " + std::string(e.what()));
                break;
            } catch (...) {
                logWarning("сторожевой поток прерван неизвестной ошибкой");
                break;
            }
        }
    });
}

/// Создаёт CFString из строки std::string.
CFStringRef cfString(const std::string &value)
{
    return CFStringCreateWithCString(kCFAllocatorDefault, value.c_str(), kCFStringEncodingUTF8);
}

/// Преобразует CFString в std::string.
std::string toStdString(CFStringRef value)
{
    if (!value)
        return {};
    char buffer[1024] = {0};
    if (!CFStringGetCString(value, buffer, sizeof(buffer), kCFStringEncodingUTF8))
        return {};
    return buffer;
}

/// UUID primary-сетевого сервиса (тот, через который идёт весь трафик).
std::string primaryServiceId()
{
    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return {};

    CFTypeRef value = SCDynamicStoreCopyValue(store, CFSTR("State:/Network/Global/IPv4"));
    std::string result;
    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        CFTypeRef primary = CFDictionaryGetValue((CFDictionaryRef)value, CFSTR("PrimaryService"));
        if (primary && CFGetTypeID(primary) == CFStringGetTypeID())
            result = toStdString((CFStringRef)primary);
    }
    if (value)
        CFRelease(value);
    CFRelease(store);
    return result;
}

/// Читает ручные адреса DNS из зоны Setup.
///
/// Зона Setup — это то, что система применяет прямо сейчас и за чем
/// следят другие клиенты OpenVPN. Конфигурация протокола в
/// SystemConfiguration — лишь источник настроек: система пересобирает из
/// неё зону Setup заново, поэтому читать адреса нужно именно оттуда.
std::vector<std::string> readSetupServers(const std::string &serviceId)
{
    std::vector<std::string> servers;

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return servers;

    const std::string key = "Setup:/Network/Service/" + serviceId + "/DNS";
    CFStringRef cfKey = cfString(key);
    CFTypeRef value = SCDynamicStoreCopyValue(store, cfKey);
    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        CFTypeRef addresses = CFDictionaryGetValue((CFDictionaryRef)value, CFSTR("ServerAddresses"));
        if (addresses && CFGetTypeID(addresses) == CFArrayGetTypeID())
        {
            CFArrayRef array = (CFArrayRef)addresses;
            for (CFIndex i = 0; i < CFArrayGetCount(array); ++i)
            {
                CFTypeRef item = CFArrayGetValueAtIndex(array, i);
                if (item && CFGetTypeID(item) == CFStringGetTypeID())
                    servers.push_back(toStdString((CFStringRef)item));
            }
        }
    }
    if (value)
        CFRelease(value);
    CFRelease(cfKey);
    CFRelease(store);
    return servers;
}

ServiceInfo readService(const std::string &serviceId)
{
    ServiceInfo info;

    CFStringRef cfServiceId = cfString(serviceId);
    if (!cfServiceId)
        return info;

    SCPreferencesRef preferences = SCPreferencesCreate(kCFAllocatorDefault, CFSTR("zae"), nullptr);
    if (preferences)
    {
        SCNetworkServiceRef service = SCNetworkServiceCopy(preferences, cfServiceId);
        if (service)
        {
            CFStringRef name = SCNetworkServiceGetName(service);
            if (name)
                info.name = toStdString(name);
            CFRelease(service);
            info.valid = true;
        }
        CFRelease(preferences);
    }

    info.servers = readSetupServers(serviceId);

    CFRelease(cfServiceId);
    return info;
}

/// Записывает адреса DNS в конфигурацию сервиса и применяет изменения.
///
/// Пустой список серверов означает «убрать ручные адреса» (вернуться к DHCP).
bool writeServers(const std::string &serviceId,
                  const std::vector<std::string> &servers,
                  std::string *error)
{
    auto fail = [error](const std::string &message) {
        if (error)
            *error = message;
        return false;
    };

    CFStringRef cfServiceId = cfString(serviceId);
    if (!cfServiceId)
        return fail("не удалось сформировать идентификатор сетевого сервиса");

    SCPreferencesRef preferences = SCPreferencesCreate(kCFAllocatorDefault, CFSTR("zae"), nullptr);
    if (!preferences)
    {
        CFRelease(cfServiceId);
        return fail("не удалось открыть настройки SystemConfiguration");
    }

    if (!SCPreferencesLock(preferences, true))
    {
        CFRelease(cfServiceId);
        CFRelease(preferences);
        return fail("нет прав на изменение настроек сети (нужны права root)");
    }

    SCNetworkServiceRef service = SCNetworkServiceCopy(preferences, cfServiceId);
    if (!service)
    {
        SCPreferencesUnlock(preferences);
        CFRelease(cfServiceId);
        CFRelease(preferences);
        return fail("сетевой сервис не найден в настройках");
    }

    SCNetworkProtocolRef protocol = SCNetworkServiceCopyProtocol(service, kSCNetworkProtocolTypeDNS);
    if (!protocol)
    {
        CFRelease(service);
        SCPreferencesUnlock(preferences);
        CFRelease(cfServiceId);
        CFRelease(preferences);
        return fail("у сетевого сервиса нет протокола DNS");
    }

    CFDictionaryRef current = SCNetworkProtocolGetConfiguration(protocol);
    CFMutableDictionaryRef updated = CFDictionaryCreateMutable(
        kCFAllocatorDefault, 0, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    if (current)
    {
        // Копируем текущие значения: в конфигурации протокола DNS есть и
        // другие поля, которые нужно сохранить.
        const CFIndex count = CFDictionaryGetCount(current);
        if (count > 0)
        {
            const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            const void **values = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            if (keys && values)
            {
                CFDictionaryGetKeysAndValues(current, keys, values);
                for (CFIndex i = 0; i < count; ++i)
                {
                    // Все ключи сохраняются, включая служебные: они
                    // принадлежат другим клиентам OpenVPN, и их удаление
                    // сломало бы чужое состояние.
                    CFDictionarySetValue(updated, keys[i], values[i]);
                }
            }
            std::free(keys);
            std::free(values);
        }
    }

    if (servers.empty())
        CFDictionaryRemoveValue(updated, CFSTR("ServerAddresses"));
    else
    {
        CFMutableArrayRef array = CFArrayCreateMutable(kCFAllocatorDefault, 0, &kCFTypeArrayCallBacks);
        for (const auto &server : servers)
        {
            CFStringRef value = cfString(server);
            if (value)
            {
                CFArrayAppendValue(array, value);
                CFRelease(value);
            }
        }
        CFDictionarySetValue(updated, CFSTR("ServerAddresses"), array);
        CFRelease(array);
    }

    SCNetworkProtocolSetConfiguration(protocol, updated);
    CFRelease(updated);

    const bool committed = SCPreferencesCommitChanges(preferences);
    const bool applied = committed && SCPreferencesApplyChanges(preferences);

    SCPreferencesUnlock(preferences);
    CFRelease(protocol);
    CFRelease(service);
    CFRelease(cfServiceId);
    CFRelease(preferences);

    if (!committed)
        return fail("не удалось сохранить настройки сети");
    if (!applied)
        return fail("система не применила новые настройки сети");

    // Система применяет новую конфигурацию только после уведомления: без
    // него записанные адреса остаются в настройках, но не используются.
    notifyNetworkReconfiguration();
    return true;
}

/// Записывает адреса DNS через динамическое хранилище настроек.
///
/// Путь не требует блокировки SystemConfiguration, поэтому работает, даже
/// когда настройки заняты другим процессом. Требует прав root.
bool writeServersViaStore(const std::string &serviceId,
                          const std::vector<std::string> &servers,
                          std::string *error)
{
    auto fail = [error](const std::string &message) {
        if (error)
            *error = message;
        return false;
    };

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return fail("не удалось открыть динамическое хранилище настроек");

    const std::string key = "Setup:/Network/Service/" + serviceId + "/DNS";
    CFStringRef cfKey = cfString(key);
    CFTypeRef value = SCDynamicStoreCopyValue(store, cfKey);

    CFMutableDictionaryRef updated = CFDictionaryCreateMutable(
        kCFAllocatorDefault, 0, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);

    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        // Копируем словарь целиком: чужие служебные ключи должны остаться
        // на месте, иначе другой клиент OpenVPN потеряет своё состояние.
        const CFIndex count = CFDictionaryGetCount((CFDictionaryRef)value);
        if (count > 0)
        {
            const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            const void **values = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            if (keys && values)
            {
                CFDictionaryGetKeysAndValues((CFDictionaryRef)value, keys, values);
                for (CFIndex i = 0; i < count; ++i)
                    CFDictionarySetValue(updated, keys[i], values[i]);
            }
            std::free(keys);
            std::free(values);
        }
    }

    if (servers.empty())
    {
        CFDictionaryRemoveValue(updated, CFSTR("ServerAddresses"));
    }
    else
    {
        CFMutableArrayRef array = CFArrayCreateMutable(kCFAllocatorDefault, 0, &kCFTypeArrayCallBacks);
        for (const auto &server : servers)
        {
            CFStringRef entry = cfString(server);
            if (entry)
            {
                CFArrayAppendValue(array, entry);
                CFRelease(entry);
            }
        }
        CFDictionarySetValue(updated, CFSTR("ServerAddresses"), array);
        CFRelease(array);
    }

    const bool ok = SCDynamicStoreSetValue(store, cfKey, updated);

    CFRelease(updated);
    if (value)
        CFRelease(value);
    CFRelease(cfKey);
    CFRelease(store);

    if (!ok)
        return fail("не удалось записать настройки DNS в динамическое хранилище");

    // Система применяет новую конфигурацию только после уведомления: без
    // него записанные адреса остаются в настройках, но не используются.
    notifyNetworkReconfiguration();
    return true;
}

/// Снимает копию словаря настроек DNS primary-сервиса.
///
/// Возвращается ненулевой указатель, который нужно освободить. Копия нужна,
/// чтобы сохранить служебные ключи других клиентов OpenVPN: запись через
/// SystemConfiguration пересобирает этот словарь заново и чужие ключи в нём
/// пропадают.
CFDictionaryRef copySetupDnsDict(const std::string &serviceId)
{
    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return nullptr;

    const std::string key = "Setup:/Network/Service/" + serviceId + "/DNS";
    CFStringRef cfKey = cfString(key);
    CFTypeRef value = SCDynamicStoreCopyValue(store, cfKey);

    CFDictionaryRef result = nullptr;
    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        const CFIndex count = CFDictionaryGetCount((CFDictionaryRef)value);
        if (count > 0)
        {
            CFMutableDictionaryRef copy = CFDictionaryCreateMutable(
                kCFAllocatorDefault, 0, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
            const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            const void **values = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            if (keys && values)
            {
                CFDictionaryGetKeysAndValues((CFDictionaryRef)value, keys, values);
                for (CFIndex i = 0; i < count; ++i)
                    CFDictionarySetValue(copy, keys[i], values[i]);
            }
            std::free(keys);
            std::free(values);
            result = copy;
        }
    }

    if (value)
        CFRelease(value);
    CFRelease(cfKey);
    CFRelease(store);
    return result;
}

/// Возвращает служебные ключи других клиентов OpenVPN на место.
///
/// Запись через SystemConfiguration пересобирает словарь настроек DNS заново,
/// и служебные ключи «OpenVPNConnectOrig*» в нём пропадают: чужой клиент
/// теряет сохранённое состояние и может восстановить не те адреса. Здесь
/// ключи возвращаются на место, а вместе с ними — адреса DNS, которые ZAE
/// применяет.
///
/// Функция ничего не удаляет: чужие ключи только возвращаются.
///
/// Требует прав root: запись в динамическое хранилище настроек доступна
/// только привилегированному процессу.
bool reinjectForeignKeys(const std::string &serviceId,
                         CFDictionaryRef snapshot,
                         const std::vector<std::string> &servers)
{
    if (!snapshot)
        return true;

    // Ключи, которые нужно вернуть: только те, что принадлежат другим
    // клиентам OpenVPN.
    std::vector<std::pair<CFStringRef, CFTypeRef>> foreign;
    const CFIndex count = CFDictionaryGetCount(snapshot);
    if (count > 0)
    {
        const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * count));
        const void **values = static_cast<const void **>(std::malloc(sizeof(void *) * count));
        if (keys && values)
        {
            CFDictionaryGetKeysAndValues(snapshot, keys, values);
            for (CFIndex i = 0; i < count; ++i)
            {
                if (CFGetTypeID(keys[i]) != CFStringGetTypeID())
                    continue;
                if (!isForeignArtifactKey((CFStringRef)keys[i]))
                    continue;
                foreign.emplace_back((CFStringRef)keys[i], values[i]);
            }
        }
        std::free(keys);
        std::free(values);
    }

    if (foreign.empty())
        return true;

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return false;

    const std::string key = "Setup:/Network/Service/" + serviceId + "/DNS";
    CFStringRef cfKey = cfString(key);
    CFTypeRef current = SCDynamicStoreCopyValue(store, cfKey);

    CFMutableDictionaryRef updated = CFDictionaryCreateMutable(
        kCFAllocatorDefault, 0, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);

    if (current && CFGetTypeID(current) == CFDictionaryGetTypeID())
    {
        const CFIndex currentCount = CFDictionaryGetCount((CFDictionaryRef)current);
        if (currentCount > 0)
        {
            const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * currentCount));
            const void **values = static_cast<const void **>(std::malloc(sizeof(void *) * currentCount));
            if (keys && values)
            {
                CFDictionaryGetKeysAndValues((CFDictionaryRef)current, keys, values);
                for (CFIndex i = 0; i < currentCount; ++i)
                    CFDictionarySetValue(updated, keys[i], values[i]);
            }
            std::free(keys);
            std::free(values);
        }
    }

    // Чужие ключи возвращаются на место. Те, что уже появились (чужой клиент
    // успел их записать сам), не перезаписываются.
    for (const auto &entry : foreign)
    {
        if (!CFDictionaryGetValue(updated, entry.first))
            CFDictionarySetValue(updated, entry.first, entry.second);
    }

    // Адреса DNS записываются тем же путём: словарь настроек должен
    // содержать и адреса ZAE, и чужие служебные ключи.
    if (servers.empty())
    {
        CFDictionaryRemoveValue(updated, CFSTR("ServerAddresses"));
    }
    else
    {
        CFMutableArrayRef array = CFArrayCreateMutable(kCFAllocatorDefault, 0, &kCFTypeArrayCallBacks);
        for (const auto &server : servers)
        {
            CFStringRef entry = cfString(server);
            if (entry)
            {
                CFArrayAppendValue(array, entry);
                CFRelease(entry);
            }
        }
        CFDictionarySetValue(updated, CFSTR("ServerAddresses"), array);
        CFRelease(array);
    }

    const bool ok = SCDynamicStoreSetValue(store, cfKey, updated);

    CFRelease(updated);
    if (current)
        CFRelease(current);
    CFRelease(cfKey);
    CFRelease(store);
    return ok;
}

/// Записывает адреса DNS через утилиту networksetup.
///
/// Утилита переписывает конфигурацию DNS сервиса целиком и удаляет
/// служебные ключи «OpenVPNConnectOrig*», которые принадлежат другим
/// клиентам OpenVPN. Поэтому путь применяется только когда таких ключей
/// в системе нет.
bool writeServersViaNetworksetup(const std::string &serviceName,
                                 const std::vector<std::string> &servers,
                                 std::string *error)
{
    if (serviceName.empty())
    {
        if (error)
            *error = "не удалось определить имя сетевого сервиса";
        return false;
    }

    std::ostringstream command;
    command << "/usr/sbin/networksetup -setdnsservers ";
    command << '"' << serviceName << '"';
    if (servers.empty())
        command << " empty";
    else
    {
        for (const auto &server : servers)
            command << ' ' << server;
    }

    const int result = std::system(command.str().c_str());
    if (result != 0)
    {
        if (error)
            *error = "networksetup не смог применить настройки DNS";
        return false;
    }
    return true;
}

/// Сообщает системе, что настройки сети изменились.
///
/// Система применяет новую конфигурацию DNS только после уведомления:
/// без него записанные адреса остаются в настройках, но не используются.
/// Так же поступает штатный механизм ядра OpenVPN 3.
void notifyNetworkReconfiguration()
{
    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
        return;
    SCDynamicStoreNotifyValue(store, CFSTR("Setup:/Network/Global/IPv4"));
    CFRelease(store);
}

/// Адреса DNS, которые система применяет прямо сейчас.
///
/// Это фактически действующие резолверы: читаются из вывода `scutil --dns`.
/// Именно их нужно проверять после записи — конфигурация сервиса может
/// измениться, а система продолжит использовать прежние адреса.
std::vector<std::string> effectiveDnsServersImpl()
{
    std::vector<std::string> result;

    FILE *pipe = ::popen("/usr/sbin/scutil --dns 2>/dev/null", "r");
    if (!pipe)
        return result;

    char buffer[1024];
    while (std::fgets(buffer, sizeof(buffer), pipe) != nullptr)
    {
        std::string line(buffer);
        // Строки вида «  nameserver[0] : 192.168.255.1».
        const size_t indent = line.find_first_not_of(" \t");
        if (indent == std::string::npos)
            continue;
        line = line.substr(indent);
        if (line.rfind("nameserver[", 0) != 0)
            continue;
        const size_t colon = line.find(':');
        if (colon == std::string::npos)
            continue;
        std::string address = line.substr(colon + 1);
        const size_t begin = address.find_first_not_of(" \t\r\n");
        if (begin == std::string::npos)
            continue;
        const size_t end = address.find_last_not_of(" \t\r\n");
        address = address.substr(begin, end - begin + 1);
        if (!address.empty()
            && std::find(result.begin(), result.end(), address) == result.end())
        {
            result.push_back(address);
        }
    }
    ::pclose(pipe);

    return result;
}

/// Ждёт, пока в зоне Setup появятся нужные адреса.
///
/// Запись в конфигурацию сервиса применяется системой не мгновенно:
/// зона Setup пересобирается с небольшой задержкой.
bool waitForServers(const std::string &serviceId,
                    const std::vector<std::string> &servers,
                    int timeoutMs)
{
    const int stepMs = 100;
    for (int waited = 0; waited <= timeoutMs; waited += stepMs)
    {
        if (sameServers(readService(serviceId).servers, servers))
            return true;
        std::this_thread::sleep_for(std::chrono::milliseconds(stepMs));
    }
    return false;
}

/// Сбрасывает кэш DNS, чтобы новая конфигурация вступила в силу сразу.
void flushDnsCache()
{
    // Ошибки здесь не критичны: кэш обновится и без сброса.
    if (std::system("/usr/bin/dscacheutil -flushcache") != 0)
    {
    }
    if (std::system("/usr/bin/killall -HUP mDNSResponder") != 0)
    {
    }
}

/// Сохраняет исходные настройки DNS в файл состояния.
///
/// Файл нужен для восстановления после аварийного завершения процесса.
void saveStateFile(const SavedState &state)
{
    // Каталог для файла состояния создаётся помощником, который работает
    // с правами root; при его отсутствии запись не удаётся, и восстановление
    // после аварийного завершения не сработает.
    const size_t slash = g_stateFilePath.find_last_of('/');
    if (slash != std::string::npos)
    {
        const std::string directory = g_stateFilePath.substr(0, slash);
        if (!directory.empty())
        {
            const std::string command = "mkdir -p '" + directory + "' && chmod 700 '" + directory + "'";
            if (std::system(command.c_str()) != 0)
                return;
        }
    }

    std::ofstream file(g_stateFilePath, std::ios::trunc);
    if (!file)
        return;

    // Формат v2: каждая строка начинается с вида записи. Такой формат
    // однозначно разбирается и позволяет хранить несколько сервисов.
    file << "zae-dns-state 2\n";
    const auto writeService = [&file](const SavedService &service) {
        file << "service " << service.id << '\n';
        file << "name " << service.name << '\n';
        for (const auto &server : service.servers)
            file << "original " << server << '\n';
    };
    writeService(state.current);
    for (const auto &service : state.previous)
        writeService(service);
    for (const auto &server : state.appliedServers)
        file << "applied " << server << '\n';
    for (const auto &server : state.fallbackServers)
        file << "fallback " << server << '\n';
    file.flush();
}

/// Состояние, прочитанное из файла состояния.
struct StateFile {
    SavedService current;
    std::vector<SavedService> previous;
    std::vector<std::string> applied;
    std::vector<std::string> fallback;
};

/// Читает файл состояния DNS.
///
/// Поддерживаются два формата: v2 (текущий) и v1 (идентификатор сервиса,
/// имя и список исходных адресов). Возвращает false, если файл отсутствует
/// или не разбирается.
bool parseStateFile(const std::string &path, StateFile &out)
{
    std::ifstream file(path);
    if (!file)
        return false;

    std::string line;
    if (!std::getline(file, line))
        return false;

    if (line.rfind("zae-dns-state ", 0) != 0)
    {
        // Формат v1: идентификатор сервиса, имя, исходные адреса.
        std::ifstream legacy(path);
        if (!legacy)
            return false;
        SavedService service;
        if (!std::getline(legacy, service.id) || service.id.empty())
            return false;
        std::getline(legacy, service.name);
        std::string server;
        while (std::getline(legacy, server))
        {
            if (!server.empty())
                service.servers.push_back(server);
        }
        out.current = service;
        return true;
    }

    std::vector<SavedService> services;
    std::vector<std::string> *servers = nullptr;
    while (std::getline(file, line))
    {
        if (line.rfind("service ", 0) == 0)
        {
            services.push_back(SavedService{});
            services.back().id = line.substr(std::string("service ").size());
            servers = &services.back().servers;
        }
        else if (line.rfind("name ", 0) == 0)
        {
            if (!services.empty())
                services.back().name = line.substr(std::string("name ").size());
        }
        else if (line.rfind("original ", 0) == 0)
        {
            if (servers)
                servers->push_back(line.substr(std::string("original ").size()));
        }
        else if (line.rfind("applied ", 0) == 0)
        {
            out.applied.push_back(line.substr(std::string("applied ").size()));
        }
        else if (line.rfind("fallback ", 0) == 0)
        {
            out.fallback.push_back(line.substr(std::string("fallback ").size()));
        }
    }

    if (services.empty())
        return false;

    out.current = services.front();
    out.previous.assign(services.begin() + 1, services.end());
    return true;
}

/// Удаляет файл состояния: настройки DNS уже восстановлены.
void removeStateFile()
{
    std::remove(g_stateFilePath.c_str());
}

/// Записывает адреса DNS и проверяет результат.
///
/// Запись может не примениться: настройки SystemConfiguration могут быть
/// заняты другим процессом, а система может откатить изменение. Поэтому
/// результат читается обратно — иначе в конфигурации могли бы остаться
/// недостижимые адреса, а сеть осталась бы без DNS.
///
/// Пути пробуются по порядку:
///   1. конфигурация сервиса через SystemConfiguration;
///   2. динамическое хранилище настроек (нужны права root);
///   3. утилита networksetup — только если в системе нет служебных ключей
///      других клиентов OpenVPN: утилита их удаляет, а это вмешательство
///      в чужое состояние.
///
/// Блокировка не удерживается: вызывается из функций, которые её уже взяли.
bool writeServersLocked(const std::string &serviceId,
                        const std::string &serviceName,
                        const std::vector<std::string> &servers,
                        std::string *error)
{
    // Снимок словаря настроек: запись через SystemConfiguration пересобирает
    // его заново, и служебные ключи другого клиента OpenVPN пропадают. По
    // снимку они возвращаются на место после записи.
    CFDictionaryRef snapshot = copySetupDnsDict(serviceId);

    std::string writeError;
    bool ok = false;
    // Путь записи пересобирает зону Setup заново — служебные ключи других
    // клиентов при этом теряются, и их нужно вернуть на место.
    bool destructive = false;

    // Пути пробуются по порядку. Причина неудачи каждого пути сохраняется:
    // конкретное сообщение («нет прав», «настройки заняты») полезнее
    // общего «система не приняла адреса».
    //
    // Основной путь — динамическое хранилище зоны Setup. Это тот же путь,
    // который использует штатный механизм ядра OpenVPN 3: он меняет
    // только словарь настроек DNS и не трогает конфигурацию сервиса.
    // Благодаря этому служебные ключи других клиентов OpenVPN остаются
    // на месте, а чужой клиент не теряет сохранённое состояние.
    {
        std::string storeError;
        if (writeServersViaStore(serviceId, servers, &storeError))
        {
            if (waitForServers(serviceId, servers, 2000))
            {
                ok = true;
            }
            else
            {
                writeError = "система не приняла записанные адреса DNS";
            }
        }
        else
        {
            writeError += "; динамическое хранилище: " + storeError;
        }
    }

    if (!ok)
    {
        // Запасной путь — конфигурация сервиса. Система пересобирает из неё
        // зону Setup, поэтому служебные ключи других клиентов приходится
        // возвращать на место после записи.
        std::string prefsError;
        if (writeServers(serviceId, servers, &prefsError))
        {
            if (waitForServers(serviceId, servers, 3000))
            {
                ok = true;
                destructive = true;
            }
            else
            {
                writeError += "; конфигурация сервиса: система не приняла "
                              "записанные адреса DNS";
            }
        }
        else
        {
            writeError += "; конфигурация сервиса: " + prefsError;
        }
    }

    if (!ok && !hasUpstreamArtifacts())
    {
        std::string networksetupError;
        if (writeServersViaNetworksetup(serviceName, servers, &networksetupError))
        {
            if (waitForServers(serviceId, servers, 2000))
            {
                ok = true;
                destructive = true;
            }
            else
            {
                writeError += "; networksetup: система не приняла записанные адреса DNS";
            }
        }
        else
        {
            writeError += "; networksetup: " + networksetupError;
        }
    }
    else if (!ok)
    {
        writeError += " (способ networksetup пропущен: он удалил бы служебные "
                      "ключи другого клиента OpenVPN)";
    }

    if (snapshot && destructive)
    {
        // Служебные ключи другого клиента возвращаются на место. Их
        // отсутствие — не повод отказываться от записи: адреса DNS уже
        // применены, а чужое состояние восстанавливается следом.
        if (!reinjectForeignKeys(serviceId, snapshot, servers))
            logWarning("не удалось вернуть служебные ключи DNS другого клиента OpenVPN");
        CFRelease(snapshot);
    }
    else if (snapshot)
    {
        CFRelease(snapshot);
    }

    if (!ok && error)
        *error = writeError;
    return ok;
}

} // namespace

bool apply(const DnsSettings &settings, std::string *error)
{
    if (settings.servers.empty())
    {
        if (error)
            *error = "сервер не прислал адреса DNS";
        return false;
    }

    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
    {
        if (error)
            *error = "не удалось определить primary-сетевой сервис";
        return false;
    }

    const ServiceInfo info = readService(serviceId);
    if (!info.valid)
    {
        if (error)
            *error = "не удалось прочитать настройки сетевого сервиса";
        return false;
    }

    // Слот DNS на macOS общий для всех клиентов OpenVPN. Если в нём есть
    // служебные ключи «OpenVPNConnectOrig*», значит другой клиент OpenVPN
    // сейчас управляет настройками DNS: он сохранил исходные значения и
    // подставил свои. Такой клиент возвращает свои адреса при любом
    // внешнем изменении — это делает его сторожевой механизм.
    //
    // Бороться за слот бессмысленно: получится непрерывное переключение
    // DNS между двумя клиентами. ZAE уступает слот целиком: туннель
    // работает, а имена разрешает системный резолвер. Чужая конфигурация
    // при этом не затрагивается вовсе.
    if (foreignClientOwnsDns()
        && (!g_saved.valid
            || ownershipOf(serviceId, g_saved.appliedServers) != Ownership::Ours))
    {
        g_conflict = true;
        logWarning("настройками DNS управляет другой клиент OpenVPN — "
                   "ZAE не применяет адреса DNS туннеля");
        return true;
    }

    if (!g_saved.valid)
    {
        // Сохраняем исходные настройки до первого изменения.
        g_saved.current = SavedService{serviceId, info.name, info.servers};
        // Резервные резолверы — те, что система применяет прямо сейчас
        // (в том числе полученные по DHCP). Без них отказ резолвера
        // туннеля оставил бы систему без рабочего DNS.
        g_saved.fallbackServers = effectiveResolvers();
        g_saved.valid = true;
    }

    // Итоговый список адресов: сначала резолверы туннеля, затем прежние
    // системные. Так система продолжит разрешать имена, даже если туннель
    // недоступен.
    std::vector<std::string> desired = settings.servers;
    if (settings.keepFallbackResolvers)
    {
        for (const auto &server : g_saved.fallbackServers)
        {
            if (std::find(desired.begin(), desired.end(), server) == desired.end())
                desired.push_back(server);
        }
    }

    std::string writeError;
    if (!writeAndVerify(serviceId, info.name, desired, &writeError))
    {
        // Занятый слот DNS — не поломка подключения: туннель работает, а
        // имена разрешает системный резолвер. Остальные ошибки делают
        // подключение неуспешным.
        if (g_conflict)
            return true;
        if (error)
            *error = writeError;
        return false;
    }

    // Действующие резолверы системы могут отличаться от записанных:
    // например, другой клиент OpenVPN вернул свои адреса. Это не повод
    // бороться за настройки — но об этом нужно сообщить.
    const std::vector<std::string> effective = effectiveDnsServers();
    if (!effective.empty()
        && std::find(effective.begin(), effective.end(), desired.front()) == effective.end())
    {
        logWarning("адреса DNS туннеля записаны, но система использует другие: "
                   + describeServers(effective));
    }
    return true;
}

bool applyServers(const std::vector<std::string> &servers, std::string *error)
{
    if (servers.empty())
    {
        if (error)
            *error = "не заданы адреса DNS";
        return false;
    }

    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
    {
        if (error)
            *error = "не удалось определить primary-сетевый сервис";
        return false;
    }

    // Слот DNS на macOS общий для всех клиентов OpenVPN. Если им управляет
    // другой клиент, ZAE не применяет адреса: чужой клиент вернёт свои
    // в течение секунды, и получится бесконечное переключение DNS.
    //
    // Это не ошибка подключения: туннель работает, а имена разрешает
    // системный резолвер. О ситуации сообщается через error.
    if (foreignClientOwnsDns()
        && (!g_saved.valid
            || ownershipOf(serviceId, g_saved.appliedServers) != Ownership::Ours))
    {
        g_conflict = true;
        logWarning("настройками DNS управляет другой клиент OpenVPN — "
                   "адреса DNS не применяются");
        if (error)
            *error = "слот DNS занят другим клиентом OpenVPN";
        return false;
    }

    const ServiceInfo info = readService(serviceId);
    if (!info.valid)
    {
        if (error)
            *error = "не удалось прочитать настройки сетевого сервиса";
        return false;
    }

    if (!g_saved.valid)
    {
        g_saved.current = SavedService{serviceId, info.name, info.servers};
        g_saved.fallbackServers = effectiveResolvers();
        g_saved.valid = true;
    }

    return writeAndVerify(serviceId, info.name, servers, error);
}

bool restore(std::string *error)
{
    stopWatchdog();

    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_saved.valid)
        return true;

    // Сервисы, конфигурацию которых мы меняли: текущий и те, что были
    // изменены до переключения сети.
    std::vector<SavedService> services = g_saved.previous;
    services.push_back(g_saved.current);

    bool allOk = true;
    for (const auto &service : services)
    {
        const Ownership ownership = ownershipOf(service.id, g_saved.appliedServers);
        if (ownership == Ownership::Foreign)
        {
            // Конфигурацию забрал другой клиент: восстанавливать поверх
            // чужих адресов нельзя, это сломало бы его работу.
            logInfo("настройки DNS сервиса «" + service.name
                    + "» изменены другим клиентом — оставляем как есть");
            continue;
        }

        std::string restoreError;
        if (!writeServersLocked(service.id, service.name, service.servers, &restoreError))
        {
            // Файл состояния сохраняем: настройки должны быть возвращены
            // при следующем запуске помощника.
            logWarning("не удалось восстановить настройки DNS сервиса «" + service.name + "»: "
                       + restoreError);
            allOk = false;
            if (error)
                *error = restoreError;
        }
    }

    if (!allOk)
        return false;

    g_saved = SavedState();
    removeStateFile();
    flushDnsCache();
    logInfo("настройки DNS восстановлены");
    return true;
}

void setStateFilePath(const std::string &path)
{
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stateFilePath = path;
}

bool restoreFromStateFile()
{
    std::lock_guard<std::mutex> lock(g_mutex);

    StateFile state;
    if (!parseStateFile(g_stateFilePath, state))
    {
        // Файла нет или он не разбирается: восстановление не требуется.
        removeStateFile();
        return false;
    }

    std::vector<SavedService> services;
    services.push_back(state.current);
    for (const auto &service : state.previous)
        services.push_back(service);

    bool allOk = true;
    for (const auto &service : services)
    {
        const Ownership ownership = ownershipOf(service.id, state.applied);
        if (ownership == Ownership::Foreign)
        {
            logInfo("настройки DNS сервиса «" + service.name
                    + "» изменены другим клиентом — оставляем как есть");
            continue;
        }

        std::string error;
        const bool ok = writeServersLocked(service.id, service.name, service.servers, &error);
        if (!ok)
        {
            // Файл состояния сохраняем: восстановление нужно повторить при
            // следующем запуске помощника.
            logWarning("не удалось восстановить настройки DNS из файла состояния: " + error);
            allOk = false;
        }
    }

    if (!allOk)
        return false;

    removeStateFile();
    flushDnsCache();
    logInfo("настройки DNS восстановлены из файла состояния");
    return true;
}

void rememberFallbackServers(const std::vector<std::string> &servers)
{
    std::lock_guard<std::mutex> lock(g_mutex);
    g_fallbackServers = servers;
}

/// Записывает адреса DNS в конфигурацию primary-сетевого сервиса.
///
/// Пустой список означает «убрать ручные адреса» (вернуться к DHCP).
bool writeSystemServers(const std::vector<std::string> &servers, std::string *error)
{
    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
    {
        if (error)
            *error = "не удалось определить primary-сетевой сервис";
        return false;
    }

    const ServiceInfo info = readService(serviceId);
    return writeServersLocked(serviceId, info.name, servers, error);
}

bool writeSystemServersViaStore(const std::vector<std::string> &servers, std::string *error)
{
    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
    {
        if (error)
            *error = "не удалось определить primary-сетевой сервис";
        return false;
    }

    return writeServersViaStore(serviceId, servers, error);
}

bool ensureFunctional(std::string *error)
{
    std::lock_guard<std::mutex> lock(g_mutex);

    // Если ZAE не менял настройки DNS, вмешиваться нельзя: конфигурация
    // может принадлежать другому клиенту, и её перезапись станет
    // конфликтом. Восстанавливать работоспособность в этом случае нечего.
    if (!g_saved.valid && g_fallbackServers.empty())
    {
        logInfo("настройки DNS не изменялись ZAE — вмешательство не требуется");
        return true;
    }

    if (systemResolves())
        return true;

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
    {
        if (error)
            *error = "не удалось определить primary-сетевой сервис";
        return false;
    }

    // Конфигурация, принадлежащая другому клиенту, не переписывается:
    // это вызвало бы конфликт двух клиентов OpenVPN.
    const Ownership ownership = ownershipOf(serviceId, g_saved.appliedServers);
    if (ownership == Ownership::Foreign)
    {
        if (error)
            *error = "настройками DNS управляет другой клиент";
        logWarning("система не отвечает, но настройками DNS управляет другой клиент — "
                   "оставляем конфигурацию как есть");
        return false;
    }

    // Система не разрешает имена: значит, рабочий DNS потерян. Возвращаем
    // резолверы, которые гарантированно работали до подключения, а если
    // их нет — публичные адреса. Отсутствие DNS недопустимо ни при каких
    // обстоятельствах.
    std::vector<std::string> candidates;
    if (g_saved.valid)
    {
        for (const auto &server : g_saved.fallbackServers)
            candidates.push_back(server);
    }
    for (const auto &server : g_fallbackServers)
    {
        if (std::find(candidates.begin(), candidates.end(), server) == candidates.end())
            candidates.push_back(server);
    }
    if (candidates.empty())
        candidates = {"1.1.1.1", "8.8.8.8"};

    std::string writeError;
    const std::string serviceName = readService(serviceId).name;
    bool ok = writeServersLocked(serviceId, serviceName, candidates, &writeError);
    if (ok)
    {
        flushDnsCache();
        if (g_saved.valid)
            g_saved.appliedServers = candidates;
    }

    if (!ok)
    {
        if (error)
            *error = writeError;
        logWarning("не удалось вернуть рабочие адреса DNS: " + writeError);
        return false;
    }

    if (!systemResolves())
    {
        if (error)
            *error = "после восстановления DNS система не отвечает";
        logWarning("после восстановления DNS система не отвечает");
        return false;
    }

    logInfo("работоспособность DNS восстановлена: " + describeServers(candidates));
    return true;
}

std::string describe()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return "primary-сервис не определён";

    const ServiceInfo info = readService(serviceId);
    std::string result = "сервис " + info.name;
    if (info.servers.empty())
        return result + ", адреса: нет (DHCP)";

    result += ", адреса:";
    for (const auto &server : info.servers)
        result += " " + server;
    return result;
}

bool isApplied()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_saved.valid;
}

std::string ownershipState()
{
    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return "unknown";

    switch (ownershipOf(serviceId, g_saved.appliedServers))
    {
    case Ownership::Ours:
        return "ours";
    case Ownership::Reset:
        return "reset";
    case Ownership::Foreign:
        return "foreign";
    }
    return "unknown";
}

bool upstreamArtifactsPresent()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    return hasUpstreamArtifacts();
}

bool foreignClientOwnsSlot()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    return foreignClientOwnsDns();
}

bool conflictDetected()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_conflict;
}

std::vector<std::string> effectiveServers()
{
    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return {};

    const ServiceInfo info = readService(serviceId);
    return info.servers;
}

std::vector<std::string> effectiveDnsServers()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    return effectiveDnsServersImpl();
}

std::vector<std::string> systemResolvers()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    return effectiveResolvers();
}

} // namespace macdns
} // namespace zae::core

#else // !__APPLE__

#include <string>

namespace zae::core {
namespace macdns {

bool apply(const DnsSettings &settings, std::string *error)
{
    if (error)
        *error = "управление системным DNS реализовано только для macOS";
    return false;
}

bool applyServers(const std::vector<std::string> &servers, std::string *error)
{
    (void)servers;
    if (error)
        *error = "управление системным DNS реализовано только для macOS";
    return false;
}

bool restore(std::string *error)
{
    return true;
}

void setStateFilePath(const std::string &path)
{
}

bool restoreFromStateFile()
{
    return false;
}


bool ensureFunctional(std::string *error)
{
    return true;
}

void rememberFallbackServers(const std::vector<std::string> &servers)
{
    (void)servers;
}

bool writeSystemServers(const std::vector<std::string> &servers, std::string *error)
{
    (void)servers;
    (void)error;
    return true;
}

bool writeSystemServersViaStore(const std::vector<std::string> &servers, std::string *error)
{
    (void)servers;
    (void)error;
    return true;
}

std::string describe()
{
    return "управление системным DNS не поддерживается на этой платформе";
}

bool isApplied()
{
    return false;
}

std::string ownershipState()
{
    return "unknown";
}

bool upstreamArtifactsPresent()
{
    return false;
}

bool conflictDetected()
{
    return false;
}

std::vector<std::string> systemResolvers()
{
    return {};
}

std::vector<std::string> effectiveServers()
{
    return {};
}

std::vector<std::string> effectiveDnsServers()
{
    return {};
}

} // namespace macdns
} // namespace zae::core

#endif // __APPLE__
