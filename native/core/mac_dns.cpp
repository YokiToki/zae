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

/// Сохранённые исходные настройки DNS.
struct SavedState {
    bool valid = false;
    std::string serviceId;
    std::string serviceName;
    std::vector<std::string> servers;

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

/// Адреса, записанные в конфигурацию сервиса.
std::vector<std::string> g_appliedServers;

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
/// При stripArtifacts из конфигурации удаляются служебные ключи
/// штатного механизма ядра.
bool writeServers(const std::string &serviceId,
                  const std::vector<std::string> &servers,
                  std::string *error,
                  bool stripArtifacts = false);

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

/// Убирает из настроек сервиса следы штатного механизма ядра.
///
/// Ядро OpenVPN 3 (MacDNS) перед изменением DNS сохраняет прежние
/// значения в служебных ключах «OpenVPNConnectOrig*». Если такие ключи
/// остались в системе, штатный resetdns считает их «сохранённым
/// состоянием» и удаляет ServerAddresses — то есть стирает системный DNS
/// целиком. Поэтому ключи удаляются, как только их замечает ZAE.
bool removeUpstreamArtifacts(std::string *error)
{
    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return true;

    SCDynamicStoreRef store = SCDynamicStoreCreate(kCFAllocatorDefault, CFSTR("zae-dns"), nullptr, nullptr);
    if (!store)
    {
        if (error)
            *error = "не удалось открыть динамическое хранилище";
        return false;
    }

    const std::string key = "Setup:/Network/Service/" + serviceId + "/DNS";
    CFStringRef cfKey = cfString(key);
    CFTypeRef value = SCDynamicStoreCopyValue(store, cfKey);
    bool ok = true;
    if (value && CFGetTypeID(value) == CFDictionaryGetTypeID())
    {
        CFMutableDictionaryRef cleaned = CFDictionaryCreateMutable(
            kCFAllocatorDefault, 0, &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
        const CFIndex count = CFDictionaryGetCount((CFDictionaryRef)value);
        if (count > 0)
        {
            const void **keys = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            const void **values = static_cast<const void **>(std::malloc(sizeof(void *) * count));
            if (keys && values)
            {
                CFDictionaryGetKeysAndValues((CFDictionaryRef)value, keys, values);
                for (CFIndex i = 0; i < count; ++i)
                {
                    const bool artifact = CFGetTypeID(keys[i]) == CFStringGetTypeID()
                                          && CFStringHasPrefix((CFStringRef)keys[i], CFSTR("OpenVPNConnectOrig"));
                    if (!artifact)
                        CFDictionarySetValue(cleaned, keys[i], values[i]);
                }
            }
            std::free(keys);
            std::free(values);
        }

        if (CFDictionaryGetCount(cleaned) != count)
        {
            if (!SCDynamicStoreSetValue(store, cfKey, cleaned))
            {
                ok = false;
                if (error)
                    *error = "не удалось удалить служебные ключи DNS";
            }
        }
        CFRelease(cleaned);
    }
    if (value)
        CFRelease(value);
    CFRelease(cfKey);
    CFRelease(store);

    if (ok)
        return true;

    // Запасной путь: правка конфигурации сервиса через SCPreferences.
    // Он не требует root (достаточно членства в группе admin), но
    // записывает всю конфигурацию DNS целиком.
    const ServiceInfo info = readService(serviceId);
    std::string writeError;
    if (writeServers(serviceId, info.servers, &writeError, /*stripArtifacts=*/true))
        return true;

    if (error)
        *error = writeError;
    return false;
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

            std::vector<std::string> desired;
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                if (!g_saved.valid)
                    break;
                desired = g_appliedServers;
            }
            if (desired.empty())
                continue;

            const std::vector<std::string> current = effectiveServers();
            if (current == desired)
                continue;

            std::string serviceId;
            std::string serviceName;
            {
                std::lock_guard<std::mutex> lock(g_mutex);
                serviceId = g_saved.serviceId;
                serviceName = g_saved.serviceName;
            }

            logWarning("настройки DNS были изменены другим процессом, восстанавливаю");
            std::string error;
            bool ok = writeServers(serviceId, desired, &error);
            if (!ok)
                ok = writeServersViaNetworksetup(serviceName, desired, &error);
            if (ok)
            {
                flushDnsCache();
                logInfo("настройки DNS восстановлены сторожевым потоком");
            }
            else
            {
                logWarning("не удалось восстановить настройки DNS: " + error);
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

/// Читает описание сетевого сервиса: имя и адреса DNS.
ServiceInfo readService(const std::string &serviceId)
{
    ServiceInfo info;

    CFStringRef cfServiceId = cfString(serviceId);
    if (!cfServiceId)
        return info;

    SCPreferencesRef preferences = SCPreferencesCreate(kCFAllocatorDefault, CFSTR("zae"), nullptr);
    if (!preferences)
    {
        CFRelease(cfServiceId);
        return info;
    }

    SCNetworkServiceRef service = SCNetworkServiceCopy(preferences, cfServiceId);
    if (service)
    {
        CFStringRef name = SCNetworkServiceGetName(service);
        if (name)
            info.name = toStdString(name);

        SCNetworkProtocolRef protocol = SCNetworkServiceCopyProtocol(service, kSCNetworkProtocolTypeDNS);
        if (protocol)
        {
            CFDictionaryRef configuration = SCNetworkProtocolGetConfiguration(protocol);
            if (configuration)
            {
                CFTypeRef addresses = CFDictionaryGetValue(configuration, CFSTR("ServerAddresses"));
                if (addresses && CFGetTypeID(addresses) == CFArrayGetTypeID())
                {
                    CFArrayRef array = (CFArrayRef)addresses;
                    for (CFIndex i = 0; i < CFArrayGetCount(array); ++i)
                    {
                        CFTypeRef item = CFArrayGetValueAtIndex(array, i);
                        if (item && CFGetTypeID(item) == CFStringGetTypeID())
                            info.servers.push_back(toStdString((CFStringRef)item));
                    }
                }
            }
            CFRelease(protocol);
        }
        CFRelease(service);
        info.valid = true;
    }

    CFRelease(preferences);
    CFRelease(cfServiceId);
    return info;
}

/// Записывает адреса DNS в конфигурацию сервиса и применяет изменения.
///
/// Пустой список серверов означает «убрать ручные адреса» (вернуться к DHCP).
bool writeServers(const std::string &serviceId,
                  const std::vector<std::string> &servers,
                  std::string *error,
                  bool stripArtifacts)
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
                    // Служебные ключи штатного механизма ядра не сохраняются:
                    // иначе resetdns ядра восстановит их, а вместе с ними
                    // сотрёт адреса DNS сервиса.
                    if (stripArtifacts && CFGetTypeID(keys[i]) == CFStringGetTypeID()
                        && CFStringHasPrefix((CFStringRef)keys[i], CFSTR("OpenVPNConnectOrig")))
                        continue;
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
    return true;
}

/// Записывает адреса DNS через утилиту networksetup.
///
/// Используется как запасной путь: утилита работает и без блокировки
/// настроек SystemConfiguration, но требует членства в группе admin.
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

    file << state.serviceId << '\n';
    file << state.serviceName << '\n';
    for (const auto &server : state.servers)
        file << server << '\n';
    file.flush();
}

/// Удаляет файл состояния: настройки DNS уже восстановлены.
void removeStateFile()
{
    std::remove(g_stateFilePath.c_str());
}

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

/// Записывает адреса DNS и проверяет результат.
///
/// Запись может не примениться: настройки SystemConfiguration могут быть
/// заняты другим процессом, а система может откатить изменение. Поэтому
/// результат читается обратно — иначе в конфигурации могли бы остаться
/// недостижимые адреса, а сеть осталась бы без DNS.
///
/// Блокировка не удерживается: вызывается из функций, которые её уже взяли.
bool writeServersLocked(const std::string &serviceId,
                        const std::string &serviceName,
                        const std::vector<std::string> &servers,
                        std::string *error)
{
    std::string writeError;
    if (writeServers(serviceId, servers, &writeError))
    {
        if (sameServers(readService(serviceId).servers, servers))
            return true;
        writeError = "система не приняла записанные адреса DNS";
    }

    // Запасной путь: та же операция, но через networksetup.
    if (writeServersViaNetworksetup(serviceName, servers, &writeError))
    {
        if (sameServers(readService(serviceId).servers, servers))
            return true;
        writeError = "система не приняла записанные адреса DNS";
    }

    if (error)
        *error = writeError;
    return false;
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

    if (!g_saved.valid)
    {
        // Сохраняем исходные настройки до первого изменения.
        g_saved.serviceId = serviceId;
        g_saved.serviceName = info.name;
        g_saved.servers = info.servers;
        // Резервные резолверы — те, что система применяет прямо сейчас
        // (в том числе полученные по DHCP). Без них отказ резолвера
        // туннеля оставил бы систему без рабочего DNS.
        g_saved.fallbackServers = effectiveResolvers();
        g_saved.valid = true;
        saveStateFile(g_saved);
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
    if (writeServersLocked(serviceId, info.name, desired, &writeError))
    {
        flushDnsCache();
        g_appliedServers = desired;
        startWatchdog();
        logInfo("применение DNS выполнено: " + describeServers(desired));
        return true;
    }

    if (error)
        *error = writeError;
    return false;
}

bool restore(std::string *error)
{
    stopWatchdog();

    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_saved.valid)
        return true;

    std::string restoreError;
    bool ok = writeServersLocked(g_saved.serviceId, g_saved.serviceName, g_saved.servers, &restoreError);

    if (!ok)
    {
        // Файл состояния сохраняем: настройки должны быть возвращены при
        // следующем запуске помощника.
        logWarning("не удалось восстановить настройки DNS: " + restoreError);
        if (error)
            *error = restoreError;
        return false;
    }

    g_saved = SavedState();
    g_appliedServers.clear();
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

    std::ifstream file(g_stateFilePath);
    if (!file)
        return false;

    SavedState state;
    if (!std::getline(file, state.serviceId) || state.serviceId.empty())
    {
        removeStateFile();
        return false;
    }
    std::getline(file, state.serviceName);

    std::string server;
    while (std::getline(file, server))
    {
        if (!server.empty())
            state.servers.push_back(server);
    }

    if (state.serviceId.empty())
    {
        removeStateFile();
        return false;
    }

    std::string error;
    bool ok = writeServers(state.serviceId, state.servers, &error);
    if (!ok)
        ok = writeServersViaNetworksetup(state.serviceName, state.servers, &error);

    if (ok)
    {
        removeStateFile();
        flushDnsCache();
        logInfo("настройки DNS восстановлены из файла состояния");
    }
    else
    {
        // Файл состояния сохраняем: восстановление нужно повторить при
        // следующем запуске помощника.
        logWarning("не удалось восстановить настройки DNS из файла состояния: " + error);
    }
    return ok;
}

bool cleanupUpstreamArtifacts(std::string *error)
{
    std::lock_guard<std::mutex> lock(g_mutex);
    const bool ok = removeUpstreamArtifacts(error);
    if (!ok)
        logWarning("не удалось удалить служебные ключи DNS: " + (error ? *error : std::string()));
    else
        logInfo("служебные ключи штатного механизма DNS удалены");
    return ok;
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

bool ensureFunctional(std::string *error)
{
    std::lock_guard<std::mutex> lock(g_mutex);

    if (systemResolves())
        return true;
    // Система не разрешает имена: значит, рабочий DNS потерян. Возвращаем
    // резолверы, которые гарантированно работали до подключения, а если
    // их нет — публичные адреса. Отсутствие DNS недопустимо ни при каких
    // обстоятельствах.
    std::vector<std::string> candidates;
    if (g_saved.valid)
    {
        for (const auto &server : g_saved.fallbackServers)
            candidates.push_back(server);
        for (const auto &server : g_fallbackServers)
        {
            if (std::find(candidates.begin(), candidates.end(), server) == candidates.end())
                candidates.push_back(server);
        }
    }
    if (candidates.empty())
        candidates = {"1.1.1.1", "8.8.8.8"};

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
    {
        if (error)
            *error = "не удалось определить primary-сетевой сервис";
        return false;
    }

    std::string writeError;
    const std::string serviceName = readService(serviceId).name;
    bool ok = writeServersLocked(serviceId, serviceName, candidates, &writeError);
    if (ok)
    {
        flushDnsCache();
        g_appliedServers = candidates;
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

std::vector<std::string> effectiveServers()
{
    std::lock_guard<std::mutex> lock(g_mutex);

    const std::string serviceId = primaryServiceId();
    if (serviceId.empty())
        return {};

    const ServiceInfo info = readService(serviceId);
    return info.servers;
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

bool cleanupUpstreamArtifacts(std::string *error)
{
    return true;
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

std::string describe()
{
    return "управление системным DNS не поддерживается на этой платформе";
}

bool isApplied()
{
    return false;
}

std::vector<std::string> systemResolvers()
{
    return {};
}

} // namespace macdns
} // namespace zae::core

#endif // __APPLE__
