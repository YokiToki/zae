// Интеграция управления DNS с жизненным циклом туннеля ядра OpenVPN 3.
//
// Файл используется только патчем ZAE в `openvpn/tun/mac/client/tunsetup.hpp`:
// вместо штатного MacDNS (запись в динамическое хранилище) ядро вызывает
// реализацию ZAE, которая меняет конфигурацию сетевого сервиса.
//
// Заголовок подключается только из единицы трансляции ядра: он использует
// заголовки ядра, которым нужны макросы логирования, определённые там же.

#pragma once

#include <openvpn/common/action.hpp>
#include <openvpn/tun/builder/capture.hpp>

#include "zae/core/mac_dns.hpp"

#include <sstream>
#include <string>
#include <vector>

namespace zae::core {
namespace macdns {

/// Извлекает применимые адреса DNS из настроек, полученных от сервера.
///
/// macOS не умеет применять DNS-серверы с DNSSEC, шифрованием (DoH/DoT) и
/// нестандартным портом: такие серверы пропускаются.
inline std::vector<std::string> collectServers(const openvpn::TunBuilderCapture &pull)
{
    std::vector<std::string> servers;
    for (const auto &entry : pull.dns_options.servers)
    {
        const openvpn::DnsServer &server = entry.second;

        if (server.dnssec == openvpn::DnsServer::Security::Yes)
            continue;
        if (server.transport == openvpn::DnsServer::Transport::HTTPS
            || server.transport == openvpn::DnsServer::Transport::TLS)
            continue;

        bool customPort = false;
        for (const auto &address : server.addresses)
        {
            if (address.port != 0 && address.port != 53)
                customPort = true;
        }
        if (customPort)
            continue;

        for (const auto &address : server.addresses)
            servers.push_back(address.address);

        // macOS принимает один набор адресов; приоритеты серверов не поддерживаются.
        break;
    }
    return servers;
}

/// Действие применения DNS туннеля.
class ApplyDnsAction : public openvpn::Action
{
  public:
    explicit ApplyDnsAction(const DnsSettings &settings)
        : settings_(settings)
    {
    }

    void execute(std::ostream &os) override
    {
        std::string error;
        const bool ok = apply(settings_, &error);
        os << "ZaeMacDNS: применение DNS " << (ok ? "выполнено" : "не удалось: " + error)
           << std::endl;
    }

    std::string to_string() const override
    {
        std::ostringstream os;
        os << "ZaeMacDNS: применить DNS";
        for (const auto &server : settings_.servers)
            os << ' ' << server;
        return os.str();
    }

  private:
    const DnsSettings settings_;
};

/// Действие восстановления исходных настроек DNS.
class RestoreDnsAction : public openvpn::Action
{
  public:
    void execute(std::ostream &os) override
    {
        restore();
        os << "ZaeMacDNS: исходные настройки DNS восстановлены" << std::endl;
    }

    std::string to_string() const override
    {
        return "ZaeMacDNS: восстановить DNS";
    }
};

/// Регистрирует действия применения и восстановления DNS.
///
/// В список create добавляется действие применения DNS туннеля, в список
/// destroy — действие восстановления исходных настроек.
inline void addActions(const openvpn::TunBuilderCapture &pull,
                       openvpn::ActionList &create,
                       openvpn::ActionList &destroy)
{
    DnsSettings settings;
    settings.servers = collectServers(pull);

    for (const auto &domain : pull.dns_options.search_domains)
        settings.searchDomains.push_back(domain.domain);
    for (const auto &entry : pull.dns_options.servers)
    {
        for (const auto &domain : entry.second.domains)
            settings.matchDomains.push_back(domain.domain);
    }
    settings.redirectAll = settings.matchDomains.empty();

    if (settings.servers.empty())
        return;

    create.add(openvpn::Action::Ptr(new ApplyDnsAction(settings)));
    destroy.add(openvpn::Action::Ptr(new RestoreDnsAction()));
}

} // namespace macdns
} // namespace zae::core
