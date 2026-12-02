// Проверка конфигураций .ovpn.
//
// Проверка по списку разрешённых директив выполняется ДО передачи
// конфигурации в привилегированный помощник, чтобы запрещённые директивы
// (запуск внешних программ, плагины, внешние файлы) не доходили до ядра.

#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace zae::core {

/// Результат проверки конфигурации.
struct ConfigValidationResult {
    bool valid = false;
    std::string error;
    std::string rejectedDirective;
};

/// Проверяет конфигурацию по allowlist директив.
ConfigValidationResult validateConfig(const std::string& config);

/// Приводит конфигурацию к виду, поддерживаемому ядром.
///
/// Сейчас выполняется одна замена: директива `ns-cert-type server`
/// переписывается в эквивалентную `remote-cert-tls server`. Причина в том,
/// что OpenVPN 3 Core на базе mbedTLS 3 отвергает `ns-cert-type`
/// (в mbedTLS 3 отсутствует проверка Netscape-типа сертификата), а
/// `remote-cert-tls` проверяет то же самое средствами X.509 — через
/// Extended Key Usage. Директива `ns-cert-type client` для клиента
/// не имеет смысла и удаляется.
///
/// Встроенные блоки (<ca>, <cert>, <key>, …) не изменяются.
std::string normalizeConfig(const std::string& config);

/// Возвращает список разрешённых директив.
std::vector<std::string> allowedDirectives();

/// Подсеть, которую профиль забирает в туннель.
struct Subnet {
    /// Адрес сети в сетевом порядке (host-часть обнулена).
    std::uint32_t address = 0;
    /// Длина префикса.
    int prefixLength = 0;

    /// Сравнивает две подсети на пересечение.
    ///
    /// Пересечение есть, если один диапазон целиком входит в другой.
    bool overlaps(const Subnet& other) const;

    /// Возвращает подсеть в виде строки `a.b.c.d/len`.
    std::string toString() const;
};

/// План маршрутизации, запрошенный профилем.
struct RoutePlan {
    /// Требуется маршрут по умолчанию (полный туннель).
    bool fullTunnel = false;
    /// Подсети, которые профиль забирает в туннель.
    std::vector<Subnet> subnets;
};

/// Разбирает префикс подсети в виде «a.b.c.d/len».
///
/// Хост-биты адреса обнуляются: в таблице маршрутов macOS адрес сети
/// записывается сокращённо («10.8.0/24»), поэтому такое написание тоже
/// принимается. Пустая строка и «default» не являются подсетью.
bool parseSubnet(const std::string& text, Subnet* subnet);

/// Разбирает маршрутные директивы профиля.
///
/// Учитываются `redirect-gateway` (в том числе `def1`), `route` и
/// `route-ipv6`. Директивы `pull` и `push` игнорируются: фактический набор
/// маршрутов известен только после ответа сервера, поэтому проверка
/// конфликтов опирается на явные указания профиля.
RoutePlan analyzeRoutes(const std::string& config);

} // namespace zae::core
