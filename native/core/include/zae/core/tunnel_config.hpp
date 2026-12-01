// Эффективная конфигурация туннеля.
//
// Ядро OpenVPN 3 Core получает и разбирает push-опции сервера, а платформенный
// адаптер применяет полученные настройки к операционной системе. Этот
// заголовок описывает платформенно-нейтральную форму результата разбора:
// структура не зависит ни от ядра, ни от операционной системы, поэтому
// один и тот же разбор работает и на macOS, и на Android.
//
// Модель ZAE выстроена как три представления:
//
//   OriginalProfile      — файл .ovpn, как его написал пользователь;
//   ConnectionPolicy     — решения пользователя (какое DNS применять,
//                          пускать ли локальную сеть), типизированные;
//   EffectiveTunnelConfig— то, что ядро фактически разобрало из push-опций.
//
// Push-опции никогда не записываются обратно в .ovpn: исходный профиль
// остаётся неизменным, а эффективная конфигурация живёт отдельно и
// доступна для диагностики.

#pragma once

#include <string>
#include <vector>

// Заголовки ядра используют макросы логирования (OPENVPN_LOG_*), которые
// определяются в модуле журналирования ядра. Подключаем его первым, иначе
// заголовки ядра не собираются вне его собственных единиц трансляции.
#include <openvpn/log/logbase.hpp>

#include <openvpn/tun/builder/capture.hpp>

namespace zae::core {

/// Адрес тун-интерфейса, выданный сервером.
///
/// address — локальный адрес интерфейса, prefixLength — длина префикса,
/// gateway — адрес дальней стороны (в туннеле с topology subnet он может
/// быть пустым), net30 — признак топологии net30.
struct TunnelAddress {
    std::string address;
    int prefixLength = 0;
    std::string gateway;
    bool ipv6 = false;
    bool net30 = false;
};

/// Маршрут, который нужно установить в системе или, наоборот, исключить.
struct TunnelRoute {
    std::string address;
    int prefixLength = 0;
    int metric = -1;
    bool ipv6 = false;
};

/// DNS-сервер, объявленный сервером.
struct TunnelDnsServer {
    std::string address;
    int port = 0;
    bool ipv6 = false;
};

/// Эффективная конфигурация туннеля: результат разбора push-опций ядром.
struct EffectiveTunnelConfig {
    /// Имя сессии, под которым туннель виден в системе.
    std::string sessionName;

    /// MTU тун-интерфейса; 0 — значение ядра не определило.
    int mtu = 0;

    /// Адреса тун-интерфейса (IPv4 и/или IPv6).
    std::vector<TunnelAddress> addresses;

    /// Маршруты, которые нужно установить.
    std::vector<TunnelRoute> routes;

    /// Маршруты, которые нужно исключить из туннеля (локальная сеть).
    std::vector<TunnelRoute> excludedRoutes;

    /// DNS-серверы в порядке приоритета, объявленные сервером.
    std::vector<TunnelDnsServer> dnsServers;

    /// Домены поиска, объявленные сервером.
    std::vector<std::string> searchDomains;

    /// Адрес сервера OpenVPN.
    std::string remoteAddress;

    /// Сервер перенаправляет весь трафик в туннель.
    bool rerouteGateway = false;

    /// Ядро запретило IPv4 в туннеле.
    bool blockIPv4 = false;

    /// Ядро запретило IPv6 в туннеле.
    bool blockIPv6 = false;

    /// Ядро запретило DNS вне туннеля (block-outside-dns).
    bool blockOutsideDns = false;

    /// Локальная сеть остаётся вне туннеля.
    bool allowLocalLanAccess = false;

    /// Человекочитаемое описание конфигурации — для журнала и диагностики.
    std::string describe() const;
};

/// Переносит разобранную ядром конфигурацию в платформенно-нейтральную форму.
///
/// В capture собраны адреса, маршруты, DNS и MTU, полученные ядром из
/// push-опций сервера. Возвращает false, если конфигурацию применить нельзя;
/// в error записывается описание причины.
bool effectiveTunnelConfig(const openvpn::TunBuilderCapture& capture,
                            EffectiveTunnelConfig& out,
                            std::string* error);

/// Сериализует конфигурацию в JSON для передачи в платформенный слой.
///
/// Формат понимают обе платформы: Android разбирает его в Kotlin, macOS
/// использует ту же структуру напрямую.
std::string effectiveTunnelConfigToJson(const EffectiveTunnelConfig& config);

} // namespace zae::core
