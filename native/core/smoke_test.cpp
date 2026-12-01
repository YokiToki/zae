// Интеграционный smoke-тест нативного слоя.
//
// Создаёт настоящий клиент OpenVPN 3 Core и прогоняет через него разбор
// .ovpn-конфигурации. Проверяет, что ядро собрано, линкуется и работает:
// без этого теста «зелёная» сборка не означает, что ядро пригодно к
// использованию.

#include <algorithm>
#include <chrono>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <string>
#include <thread>

// Порядок включения важен и повторяет upstream (test/ovpncli/cli.cpp):
// сначала определяется платформа, затем подтягивается io слой, и только
// после этого — публичный API клиента.
#include <openvpn/common/platform.hpp>
#include <openvpn/io/io.hpp>

#include <client/ovpncli.hpp>

#include <zae/core/config_validator.hpp>
#include <zae/core/session_manager.hpp>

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

    // --- Проверка нормализации конфигурации --------------------------------

    {
        const auto normalized =
            zae::core::normalizeConfig("client\nns-cert-type server\nremote 1.2.3.4 1194\n");
        check(normalized.find("remote-cert-tls server") != std::string::npos,
              "ns-cert-type server заменяется на remote-cert-tls server");
        check(normalized.find("ns-cert-type") == std::string::npos,
              "исходная директива ns-cert-type удаляется");

        const auto normalizedClient =
            zae::core::normalizeConfig("client\nns-cert-type client\nremote 1.2.3.4 1194\n");
        check(normalizedClient.find("ns-cert-type") == std::string::npos,
              "ns-cert-type client удаляется");

        // Встроенные блоки не должны изменяться.
        const std::string withInline =
            "client\n<ca>\n-----BEGIN CERTIFICATE-----\nns-cert-type server\n"
            "-----END CERTIFICATE-----\n</ca>\n";
        const auto normalizedInline = zae::core::normalizeConfig(withInline);
        check(normalizedInline.find("-----BEGIN CERTIFICATE-----\nns-cert-type server") !=
                  std::string::npos,
              "содержимое встроенных блоков не изменяется");

        // Обычные директивы сохраняются без изменений.
        check(normalized.find("remote 1.2.3.4 1194") != std::string::npos,
              "остальные директивы сохраняются");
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

    // --- Проверка слоя сессий -----------------------------------------------

    {
        zae::core::SessionManager manager;

        bool sawError = false;
        bool sawState = false;

        const auto id = manager.createSession(
            "profile-1", profile,
            [&sawError, &sawState](const zae::core::SessionEvent &event) {
                if (event.kind == zae::core::SessionEvent::Kind::Error)
                {
                    sawError = true;
                }
                if (event.kind == zae::core::SessionEvent::Kind::StateChanged)
                {
                    sawState = true;
                }
            });

        check(!id.empty(), "менеджер выдаёт идентификатор сессии");
        check(manager.session(id) != nullptr, "сессия доступна по идентификатору");

        // Профиль без сертификатов не подключится, но слой обязан сообщить
        // об ошибке и перейти в состояние ошибки, а не зависнуть.
        for (int i = 0; i < 100 && !sawError && !sawState; ++i)
        {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
        }

        check(sawState || sawError, "сессия сообщает о своём состоянии");

        manager.stopAll();
        check(manager.sessionStates().empty(), "остановка всех сессий очищает реестр");
    }

    // --- Проверка отклонения некорректной конфигурации ----------------------

    {
        zae::core::SessionManager manager;
        bool sawError = false;

        manager.createSession(
            "profile-2", "client\nup /tmp/evil.sh\n",
            [&sawError](const zae::core::SessionEvent &event) {
                if (event.kind == zae::core::SessionEvent::Kind::Error)
                {
                    sawError = true;
                }
            });

        for (int i = 0; i < 100 && !sawError; ++i)
        {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
        }

        check(sawError, "некорректный профиль приводит к событию ошибки");
        manager.stopAll();
    }

    // --- Проверка анализа маршрутов ----------------------------------------

    {
        const auto full = zae::core::analyzeRoutes(
            "client\nredirect-gateway def1\nroute 10.8.0.0 255.255.255.0\n");
        check(full.fullTunnel, "redirect-gateway распознан как маршрут по умолчанию");
        check(full.subnets.size() == 1, "подсеть из директивы route распознана");
        check(!full.subnets.empty() && full.subnets[0].toString() == "10.8.0.0/24",
              "подсеть приведена к сетевому адресу");

        const auto split = zae::core::analyzeRoutes(
            "client\nroute 192.168.10.0 255.255.255.0\nroute 172.16.0.0 16\n");
        check(!split.fullTunnel, "профиль без redirect-gateway не является полным туннелем");
        check(split.subnets.size() == 2, "обе подсети распознаны");
        check(!split.subnets.empty() && split.subnets[1].toString() == "172.16.0.0/16",
              "маска подсети в виде длины префикса разобрана");

        const auto none = zae::core::analyzeRoutes("client\nremote 1.2.3.4 1194\n");
        check(none.subnets.empty() && !none.fullTunnel,
              "профиль без маршрутных директив не забирает подсети");

        const zae::core::Subnet narrow{0x0A080000U, 24};
        const zae::core::Subnet wide{0x0A000000U, 8};
        const zae::core::Subnet other{0xC0A80000U, 24};
        check(narrow.overlaps(wide), "подсеть внутри большей считается конфликтом");
        check(!narrow.overlaps(other), "непересекающиеся подсети конфликтом не считаются");
    }

    // --- Проверка отказа второго полного туннеля ----------------------------

    {
        zae::core::SessionManager manager;

        const auto firstId = manager.createSession(
            "profile-full-1", "client\nredirect-gateway def1\n",
            [](const zae::core::SessionEvent &) {});
        check(!firstId.empty(), "первый полный туннель создан");

        std::string secondMessage;
        manager.createSession(
            "profile-full-2", "client\nredirect-gateway def1\n",
            [&secondMessage](const zae::core::SessionEvent &event) {
                if (event.kind == zae::core::SessionEvent::Kind::Error &&
                    event.message.find("Маршрут по умолчанию") != std::string::npos)
                {
                    secondMessage = event.message;
                }
            });

        check(!secondMessage.empty(), "второй полный туннель отклонён с сообщением");
        check(secondMessage.find("уже занят") != std::string::npos,
              "сообщение называет конфликтующее соединение");

        manager.stopAll();
    }

    // --- Проверка конфликта подсетей ----------------------------------------

    {
        zae::core::SessionManager manager;

        manager.createSession("profile-subnet-1",
                              "client\nroute 10.8.0.0 255.255.255.0\n",
                              [](const zae::core::SessionEvent &) {});

        std::string conflictMessage;
        manager.createSession("profile-subnet-2",
                              "client\nroute 10.8.0.128 255.255.255.128\n",
                              [&conflictMessage](const zae::core::SessionEvent &event) {
                                  if (event.kind == zae::core::SessionEvent::Kind::Error &&
                                      event.message.find("пересекается") != std::string::npos)
                                  {
                                      conflictMessage = event.message;
                                  }
                              });

        check(!conflictMessage.empty(), "конфликтующая подсеть отклонена");
        check(conflictMessage.find("10.8.0.0/24") != std::string::npos,
              "сообщение называет конфликтующую подсеть");

        manager.stopAll();
    }

    // --- Проверка независимых split-туннелей -------------------------------

    {
        zae::core::SessionManager manager;

        std::string conflictMessage;
        manager.createSession("profile-split-1",
                              "client\nroute 10.8.0.0 255.255.255.0\n",
                              [](const zae::core::SessionEvent &) {});
        manager.createSession("profile-split-2",
                              "client\nroute 192.168.0.0 255.255.0.0\n",
                              [&conflictMessage](const zae::core::SessionEvent &event) {
                                  if (event.kind == zae::core::SessionEvent::Kind::Error &&
                                      event.message.find("пересекается") != std::string::npos)
                                  {
                                      conflictMessage = event.message;
                                  }
                              });

        check(conflictMessage.empty(), "непересекающиеся split-туннели создаются одновременно");

        manager.stopAll();
    }

    if (failures > 0)
    {
        std::cout << "ПРОВАЛЕНО проверок: " << failures << std::endl;
        return 1;
    }

    std::cout << "Все проверки пройдены" << std::endl;
    return 0;
}
