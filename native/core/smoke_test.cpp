// Интеграционный smoke-тест нативного слоя.
//
// Создаёт настоящий клиент OpenVPN 3 Core и прогоняет через него разбор
// .ovpn-конфигурации. Проверяет, что ядро собрано, линкуется и работает:
// без этого теста «зелёная» сборка не означает, что ядро пригодно к
// использованию.

#include <algorithm>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <string>

// Порядок включения важен и повторяет upstream (test/ovpncli/cli.cpp):
// сначала определяется платформа, затем подтягивается io слой, и только
// после этого — публичный API клиента.
#include <openvpn/common/platform.hpp>
#include <openvpn/io/io.hpp>

#include <client/ovpncli.hpp>

#include <zae/core/config_validator.hpp>

namespace {

// Минимальный валидный профиль: без сертификатов разбор не дойдёт до
// проверки PKI, но ошибки конфигурации будут видны.
constexpr const char *kSampleProfile = R"(client
dev tun
proto udp
remote vpn.example.com 1194
nobind
persist-key
persist-tun
resolv-retry infinite
nobind
remote-cert-tls server
verb 3
)";

int failures = 0;

void check(bool condition, const std::string &what)
{
    if (condition)
    {
        std::cout << "  OK   " << what << std::endl;
    }
    else
    {
        std::cout << "  FAIL " << what << std::endl;
        ++failures;
    }
}

/// Проверяет наличие директивы в allowlist.
bool allows(const std::string &directive)
{
    const auto &allowed = zae::core::allowedDirectives();
    return std::find(allowed.begin(), allowed.end(), directive) != allowed.end();
}

} // namespace

/// Минимальный клиент поверх API ядра.
///
/// OpenVPNClient — абстрактный класс: приложение обязано реализовать приём
/// событий и логов. В тесте нас интересует только eval_config(), поэтому
/// реализация тривиальная.
class TestClient : public openvpn::ClientAPI::OpenVPNClient
{
  public:
    void event(const openvpn::ClientAPI::Event &ev) override
    {
        lastEvent = ev.name;
        eventCount++;
    }

    void acc_event(const openvpn::ClientAPI::AppCustomControlMessageEvent &) override
    {
    }

    void log(const openvpn::ClientAPI::LogInfo &info) override
    {
        lastLog = info.text;
        logCount++;
    }

    bool pause_on_connection_timeout() override
    {
        return false;
    }

    void external_pki_cert_request(openvpn::ClientAPI::ExternalPKICertRequest &) override
    {
    }

    void external_pki_sign_request(openvpn::ClientAPI::ExternalPKISignRequest &) override
    {
    }

    std::string lastEvent;
    std::string lastLog;
    int eventCount = 0;
    int logCount = 0;
};

int main()
{
    std::cout << "zae native smoke test" << std::endl;

    // --- Проверка валидатора директив -------------------------------------

    check(allows("remote"), "директива remote разрешена");
    check(allows("dev"), "директива dev разрешена");
    check(!allows("up"), "директива up запрещена");
    check(!allows("plugin"), "директива plugin запрещена");

    const std::string profile = kSampleProfile;
    const auto validation = zae::core::validateConfig(profile);
    check(validation.valid, "профиль из образца проходит валидацию");

    const auto bad = zae::core::validateConfig("client\nup /tmp/evil.sh\n");
    check(!bad.valid, "профиль с директивой up отклоняется");
    if (!bad.valid && !bad.error.empty())
    {
        std::cout << "       причина: " << bad.error << std::endl;
    }

    // --- Проверка ядра OpenVPN 3 ------------------------------------------

    TestClient client;

    openvpn::ClientAPI::Config config;
    config.content = profile;

    const auto eval = client.eval_config(config);
    check(!eval.error, "ядро разбирает профиль без ошибок");
    if (eval.error)
    {
        std::cout << "       сообщение ядра: " << eval.message << std::endl;
    }
    else
    {
        check(!eval.profileName.empty() || !eval.friendlyName.empty(),
              "ядро возвращает имя профиля");
    }

    if (failures > 0)
    {
        std::cout << "ПРОВАЛЕНО проверок: " << failures << std::endl;
        return 1;
    }

    std::cout << "Все проверки пройдены" << std::endl;
    return 0;
}
