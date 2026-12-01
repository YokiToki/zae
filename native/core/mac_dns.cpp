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

#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <mutex>
#include <sstream>

namespace zae::core {
namespace macdns {

namespace {

/// Сохранённые исходные настройки DNS.
struct SavedState {
    bool valid = false;
    std::string serviceId;
    std::string serviceName;
    std::vector<std::string> servers;
};

std::mutex g_mutex;
SavedState g_saved;

/// Путь к файлу состояния: в нём переживают исходные настройки DNS.
std::string g_stateFilePath = "/var/run/zae/dns-state";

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
struct ServiceInfo {
    bool valid = false;
    std::string name;
    std::vector<std::string> servers;
};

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
                    CFDictionarySetValue(updated, keys[i], values[i]);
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
        g_saved.valid = true;
        saveStateFile(g_saved);
    }

    std::string writeError;
    if (writeServers(serviceId, settings.servers, &writeError))
    {
        flushDnsCache();
        return true;
    }

    // Запасной путь: та же операция, но через networksetup.
    if (writeServersViaNetworksetup(info.name, settings.servers, &writeError))
    {
        flushDnsCache();
        return true;
    }

    if (error)
        *error = writeError;
    return false;
}

void restore()
{
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_saved.valid)
        return;

    std::string error;
    if (!writeServers(g_saved.serviceId, g_saved.servers, &error))
        writeServersViaNetworksetup(g_saved.serviceName, g_saved.servers, &error);

    g_saved = SavedState();
    removeStateFile();
    flushDnsCache();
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

    removeStateFile();
    flushDnsCache();
    return ok;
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

void restore()
{
}

void setStateFilePath(const std::string &path)
{
}

bool restoreFromStateFile()
{
    return false;
}

std::string describe()
{
    return "управление системным DNS не поддерживается на этой платформе";
}

bool isApplied()
{
    return false;
}

std::vector<std::string> effectiveServers()
{
    return {};
}

} // namespace macdns
} // namespace zae::core

#endif // __APPLE__
