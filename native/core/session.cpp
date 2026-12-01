// Реализация жизненного цикла VPN-сессии поверх ядра OpenVPN 3 Core.
//
// Ядро не управляет сетевым стеком самостоятельно: на Android платформа
// создаёт тун-интерфейс (TunBuilderBase), на macOS ядро поднимает utun
// само. Транспортные сокеты ядро отдаёт наружу через socket_protect().
//
// Протокол аутентификации повторяет эталонный клиент upstream
// (openvpn3/test/ovpncli/cli.cpp):
//   1. eval_config() сообщает, нужны ли учётные данные и есть ли статический
//      challenge в профиле.
//   2. Если данные нужны, клиент предоставляет их через provide_creds().
//   3. При динамическом challenge сервер отклоняет авторизацию с cookie
//      вида CRV1:...; ядро останавливает сессию и присылает событие
//      DYNAMIC_CHALLENGE. Клиент запрашивает ответ у пользователя и
//      переподключается с provide_creds(response, dynamicChallengeCookie).
//   4. Сервер может запросить ответ без разрыва сессии (pending auth):
//      приходит сообщение INFO с префиксом CR_TEXT:. Клиент показывает
//      текст пользователю и отправляет ответ по control-каналу:
//      post_cc_msg("CR_RESPONSE," + base64(ответ)).
//
// Важно: ядро OpenVPN 3 разбирает не более одного подключения на экземпляр
// клиента (ClientState::attach() вызывается один раз), поэтому на каждую
// попытку подключения создаётся новый экземпляр ядра.

#include "zae/core/session.hpp"
#include "zae/core/config_validator.hpp"

#include <openvpn/common/base64.hpp>
#include <openvpn/common/platform.hpp>
#include <openvpn/io/io.hpp>

#include <client/ovpncli.hpp>

#include <atomic>
#include <condition_variable>
#include <mutex>
#include <sstream>
#include <thread>
#include <utility>

namespace zae::core {
namespace {

/// Учётные данные, подготовленные для передачи ядру.
struct PendingCreds {
    bool valid = false;
    std::string username;
    std::string password;
    std::string response;
    std::string dynamicChallengeCookie;
};

/// Определяет методы pending-аутентификации, объявленные профилем.
///
/// Ядро OpenVPN 3 не разбирает директиву `setenv IV_SSO ...`, поэтому список
/// методов извлекается из текста профиля и передаётся ядру программно.
/// Если профиль ничего не объявляет, используется `crtext` — challenge/response
/// в текстовом виде, который требуется серверам с OTP или внешней
/// аутентификацией.
std::string detectSsoMethods(const std::string& config) {
    std::istringstream stream(config);
    std::string line;
    while (std::getline(stream, line)) {
        const auto comment = line.find('#');
        if (comment != std::string::npos) {
            line = line.substr(0, comment);
        }

        std::istringstream fields(line);
        std::string directive;
        std::string name;
        std::string value;
        if (!(fields >> directive)) {
            continue;
        }
        if (directive != "setenv" && directive != "setenv-safe") {
            continue;
        }
        if (!(fields >> name) || name != "IV_SSO") {
            continue;
        }
        if (fields >> value) {
            return value;
        }
    }
    return "crtext";
}

/// Извлекает текст challenge из сообщения `CR_TEXT:<флаги>:<текст>`.
///
/// Флаги имеют вид `E,R` (echo, response required). Если флагов нет,
/// весь остаток сообщения считается текстом.
std::string parseCrText(const std::string& info) {
    static const std::string prefix = "CR_TEXT:";
    if (info.rfind(prefix, 0) != 0) {
        return {};
    }

    const std::string rest = info.substr(prefix.size());
    const auto separator = rest.find(':');
    if (separator == std::string::npos) {
        return rest;
    }

    const std::string flags = rest.substr(0, separator);
    bool looksLikeFlags = !flags.empty();
    for (const char symbol : flags) {
        if (symbol != 'E' && symbol != 'R' && symbol != ',') {
            looksLikeFlags = false;
            break;
        }
    }
    if (!looksLikeFlags) {
        return rest;
    }
    return rest.substr(separator + 1);
}

/// Кодирует строку в base64 для control-канала.
std::string encodeBase64(const std::string& data) {
    if (openvpn::base64) {
        return openvpn::base64->encode(data);
    }
    static const openvpn::Base64 fallback;
    return fallback.encode(data);
}

/// Адаптер ядра OpenVPN 3 Core к слою событий ZAE.
class CoreClient final : public openvpn::ClientAPI::OpenVPNClient {
  public:
    CoreClient(EventSink sink, std::shared_ptr<TunProvider> tun, SocketProtectCallback protect,
                bool requireSocketProtect)
        : sink_(std::move(sink)), tun_(std::move(tun)), protect_(std::move(protect)),
          requireSocketProtect_(requireSocketProtect) {}

    ~CoreClient() override { stop(); }

    /// Проверяет, что профиль разбирается и ядро готово к подключению.
    bool evalConfig(const std::string& config, std::string& errorOut, bool& autologin,
                    std::string& staticChallenge) {
        openvpn::ClientAPI::Config cfg;
        cfg.content = config;
        cfg.guiVersion = "zae 0.1.0";
        // Периодический тик ядра: раз в секунду ядро вызывает clock_tick(),
        // через который транслируется статистика трафика.
        cfg.clockTickMS = 1000;
        // Методы pending-аутентификации: ядро не разбирает `setenv IV_SSO`,
        // поэтому список объявляется программно и уходит на сервер в IV_SSO.
        cfg.ssoMethods = detectSsoMethods(config);
        // Без этого флага ядро игнорирует управляющие сообщения INFO и
        // INFO_PRE, в которых сервер передаёт текст challenge.
        cfg.info = true;

        const auto eval = eval_config(cfg);
        if (eval.error) {
            errorOut = eval.message.empty() ? "не удалось разобрать конфигурацию" : eval.message;
            return false;
        }
        autologin = eval.autologin;
        staticChallenge = eval.staticChallenge;
        return true;
    }

    /// Признак того, что сервер запросил динамический challenge.
    ///
    /// Ядро в этом случае останавливает сессию само, поэтому значение
    /// читается после возврата из connect().
    bool dynamicChallengePending() const { return dynamicChallenge_.load(); }

    /// Текст динамического challenge, полученный от сервера.
    const std::string& dynamicChallengeText() const { return dynamicChallengeText_; }

    /// Cookie динамического challenge (CRV1:...) для provide_creds().
    const std::string& dynamicChallengeCookie() const { return dynamicChallengeCookie_; }

    /// Признак того, что сервер ждёт ответа на challenge (pending auth).
    ///
    /// В этом случае сессия не прерывается: ответ уходит по control-каналу.
    bool challengeResponsePending() const { return challengeResponsePending_.load(); }

    /// Отправляет ответ на challenge по control-каналу.
    ///
    /// Ядро принимает ответ в формате `CR_RESPONSE,<base64>`. Метод
    /// потокобезопасен: post_cc_msg() ставит сообщение в очередь io_context.
    void postChallengeResponse(const std::string& response) {
        if (!challengeResponsePending_.exchange(false)) {
            return;
        }
        post_cc_msg("CR_RESPONSE," + encodeBase64(response));
    }

    /// Сбрасывает состояние динамического challenge перед новой попыткой.
    void clearDynamicChallenge() {
        dynamicChallenge_.store(false);
        dynamicChallengeText_.clear();
        dynamicChallengeCookie_.clear();
    }

    /// Признак того, что сервер отверг учётные данные.
    bool authFailed() const { return authFailed_.load(); }

    /// Сбрасывает признак отказа авторизации перед новой попыткой.
    void clearAuthFailed() { authFailed_.store(false); }

    /// Читает счётчики трафика тун-интерфейса.
    TrafficStats readStats() const {
        TrafficStats stats;
        const auto tun = tun_stats();
        if (tun.bytesIn > 0) {
            stats.bytesIn = static_cast<std::uint64_t>(tun.bytesIn);
        }
        if (tun.bytesOut > 0) {
            stats.bytesOut = static_cast<std::uint64_t>(tun.bytesOut);
        }
        return stats;
    }

    // --- Обработчики ядра ---------------------------------------------------

    void event(const openvpn::ClientAPI::Event& ev) override {
        SessionEvent event;

        if (ev.name == "DYNAMIC_CHALLENGE") {
            // Ядро остановило сессию и передало cookie динамического challenge.
            // Ответ пользователя запрашивает владелец сессии после выхода
            // из connect(), поэтому здесь только запоминаем данные.
            dynamicChallengeCookie_ = ev.info;
            dynamicChallengeText_ = ev.info;

            openvpn::ClientAPI::DynamicChallenge dc;
            if (openvpn::ClientAPI::OpenVPNClientHelper::parse_dynamic_challenge(ev.info, dc)) {
                dynamicChallengeText_ = dc.challenge;
            }
            dynamicChallenge_.store(true);
            return;
        }

        if (ev.name == "INFO" || ev.name == "INFO_PRE") {
            // Pending auth: сервер запросил ответ на challenge, не разрывая
            // сессию. Текст показываем пользователю, ответ уходит по
            // control-каналу через postChallengeResponse().
            if (ev.info.rfind("CR_TEXT:", 0) == 0) {
                challengeResponsePending_.store(true);
                event.kind = SessionEvent::Kind::AuthRequired;
                event.challenge.challenge = parseCrText(ev.info);
                event.challenge.isDynamic = true;
                emit(event);
                return;
            }
        }

        if (ev.name == "AUTH_FAILED") {
            // Сервер отверг учётные данные: сессия остаётся в ожидании
            // нового ввода, а не завершается.
            authFailed_.store(true);
        }

        if (ev.name == "CONNECTED") {
            event.kind = SessionEvent::Kind::StateChanged;
            event.state = SessionState::Connected;
            emit(event);
            return;
        }

        if (ev.name == "DISCONNECTED") {
            event.kind = SessionEvent::Kind::StateChanged;
            event.state = SessionState::Disconnected;
            emit(event);
            return;
        }

        if (ev.name == "RECONNECTING") {
            event.kind = SessionEvent::Kind::StateChanged;
            event.state = SessionState::Connecting;
            emit(event);
            return;
        }

        if (ev.error) {
            event.kind = SessionEvent::Kind::Error;
            event.message = ev.info.empty() ? ev.name : ev.name + ": " + ev.info;
            emit(event);
            return;
        }

        event.kind = SessionEvent::Kind::Log;
        event.message = ev.info.empty() ? ev.name : ev.name + " " + ev.info;
        emit(event);
    }

    void acc_event(const openvpn::ClientAPI::AppCustomControlMessageEvent& ev) override {
        SessionEvent event;
        event.kind = SessionEvent::Kind::Log;
        event.message = "ACC " + ev.protocol + ": " + ev.payload;
        emit(event);
    }

    void log(const openvpn::ClientAPI::LogInfo& info) override {
        SessionEvent event;
        event.kind = SessionEvent::Kind::Log;
        event.message = info.text;
        emit(event);
    }

    bool pause_on_connection_timeout() override { return true; }

    void external_pki_cert_request(openvpn::ClientAPI::ExternalPKICertRequest& req) override {
        req.error = true;
        req.errorText = "external PKI не поддерживается";
        req.invalidAlias = true;
    }

    void external_pki_sign_request(openvpn::ClientAPI::ExternalPKISignRequest& req) override {
        req.error = true;
        req.errorText = "external PKI не поддерживается";
        req.invalidAlias = true;
    }

    bool socket_protect(openvpn_io::detail::socket_type socket, std::string remote,
                        bool ipv6) override {
        if (!protect_) {
            // На macOS защита не требуется: ядро само добавляет маршрут к
            // серверу в обход туннеля. На Android отсутствие защиты — ошибка.
            return !requireSocketProtect_;
        }
        return protect_(static_cast<int>(socket), remote, ipv6);
    }

    /// Периодический тик ядра (Config::clockTickMS) — источник статистики.
    void clock_tick() override {
        SessionEvent event;
        event.kind = SessionEvent::Kind::Stats;
        event.stats = readStats();
        emit(event);
    }

    // --- TunBuilderBase ------------------------------------------------------
    //
    // Ядро разбирает push-опции сервера и передаёт результат платформенному
    // адаптеру этими обратными вызовами: адреса, маршруты, DNS, MTU.
    // Значения накапливаются в TunBuilderCapture — той же структуре, которую
    // ядро использует для штатной настройки туннеля на macOS. Применяет
    // накопленное адаптер (TunProvider).

    bool tun_builder_new() override {
        capture_.reset(new openvpn::TunBuilderCapture());
        return true;
    }

    bool tun_builder_set_remote_address(const std::string& address, bool ipv6) override {
        return capture_->tun_builder_set_remote_address(address, ipv6);
    }

    bool tun_builder_add_address(const std::string& address, int prefix_length,
                                 const std::string& gateway, bool ipv6, bool net30) override {
        return capture_->tun_builder_add_address(address, prefix_length, gateway, ipv6, net30);
    }

    bool tun_builder_set_route_metric_default(int metric) override {
        return capture_->tun_builder_set_route_metric_default(metric);
    }

    bool tun_builder_reroute_gw(bool ipv4, bool ipv6, unsigned int flags) override {
        return capture_->tun_builder_reroute_gw(ipv4, ipv6, flags);
    }

    bool tun_builder_add_route(const std::string& address, int prefix_length, int metric,
                               bool ipv6) override {
        return capture_->tun_builder_add_route(address, prefix_length, metric, ipv6);
    }

    bool tun_builder_exclude_route(const std::string& address, int prefix_length, int metric,
                                   bool ipv6) override {
        return capture_->tun_builder_exclude_route(address, prefix_length, metric, ipv6);
    }

    bool tun_builder_set_dns_options(const openvpn::DnsOptions& dns) override {
        return capture_->tun_builder_set_dns_options(dns);
    }

    bool tun_builder_set_mtu(int mtu) override {
        return capture_->tun_builder_set_mtu(mtu);
    }

    bool tun_builder_set_session_name(const std::string& name) override {
        return capture_->tun_builder_set_session_name(name);
    }

    bool tun_builder_set_allow_family(int af, bool allow) override {
        return capture_->tun_builder_set_allow_family(af, allow);
    }

    bool tun_builder_set_allow_local_dns(bool allow) override {
        return capture_->tun_builder_set_allow_local_dns(allow);
    }

    bool tun_builder_persist() override { return false; }

    int tun_builder_establish() override {
        if (!tun_) {
            emitError("не удалось создать тун-интерфейс");
            return -1;
        }
        if (!capture_) {
            emitError("ядро не передало конфигурацию туннеля");
            return -1;
        }
        std::string error;
        const int fd = tun_->establishConfig(*capture_, &error);
        if (fd < 0) {
            emitError(error.empty() ? "не удалось создать тун-интерфейс" : error);
            return -1;
        }
        return fd;
    }

    void tun_builder_teardown(bool disconnect) override {
        if (tun_) {
            tun_->teardown();
        }
    }

  private:
    void emit(const SessionEvent& event) {
        if (sink_) {
            sink_(event);
        }
    }

    void emitError(const std::string& message) {
        SessionEvent event;
        event.kind = SessionEvent::Kind::Error;
        event.message = message;
        emit(event);
    }

    EventSink sink_;
    std::shared_ptr<TunProvider> tun_;
    SocketProtectCallback protect_;
    bool requireSocketProtect_ = false;

    /// Конфигурация туннеля, накопленная из обратных вызовов ядра.
    openvpn::TunBuilderCapture::Ptr capture_;

    std::atomic<bool> dynamicChallenge_{false};
    std::atomic<bool> authFailed_{false};
    std::atomic<bool> challengeResponsePending_{false};
    std::string dynamicChallengeText_;
    std::string dynamicChallengeCookie_;
};

} // namespace

struct Session::Impl {
    std::string id;
    std::string profileId;

    mutable std::mutex mutex;
    std::condition_variable credsReady;

    SessionState state = SessionState::Disconnected;
    TrafficStats stats;
    EventSink sink;

    std::shared_ptr<CoreClient> client;
    std::thread worker;
    std::atomic<bool> stopRequested{false};

    /// Текст конфигурации, с которым запускается сессия.
    std::string config;

    /// Параметры подключения, используемые при создании ядра.
    std::shared_ptr<TunProvider> tun;
    SocketProtectCallback protect;
    bool requireSocketProtect = false;

    /// Учётные данные, ожидающие от пользователя.
    PendingCreds pending;

    /// Признак того, что пользователь отменил текущий запрос ввода.
    bool authCancelled = false;

    void emit(const SessionEvent& event) {
        EventSink sinkCopy;
        {
            std::lock_guard<std::mutex> lock(mutex);
            sinkCopy = sink;
        }
        if (sinkCopy) {
            sinkCopy(event);
        }
    }

    /// Создаёт новый экземпляр ядра для очередной попытки подключения.
    ///
    /// Ядро допускает только одно подключение на экземпляр клиента, поэтому
    /// на каждую попытку (в том числе после challenge) создаётся новый.
    std::shared_ptr<CoreClient> createClient() {
        auto created = std::make_shared<CoreClient>(
            [this](const SessionEvent& event) {
                if (event.kind == SessionEvent::Kind::Stats) {
                    std::lock_guard<std::mutex> lock(mutex);
                    stats = event.stats;
                }
                if (event.kind == SessionEvent::Kind::StateChanged) {
                    // Ядро сообщает об establishment/разрыве соединения
                    // самостоятельно: без этого состояние сессии оставалось
                    // бы «Подключение» даже после успешного соединения.
                    {
                        std::lock_guard<std::mutex> lock(mutex);
                        state = event.state;
                    }
                }
                emit(event);
            },
            tun, protect, requireSocketProtect);
        {
            std::lock_guard<std::mutex> lock(mutex);
            client = created;
        }
        return created;
    }

    void setState(SessionState newState) {
        {
            std::lock_guard<std::mutex> lock(mutex);
            state = newState;
        }
        SessionEvent event;
        event.kind = SessionEvent::Kind::StateChanged;
        event.state = newState;
        emit(event);
    }

    /// Запрашивает у пользователя учётные данные и ждёт их.
    ///
    /// wantsResponse различает два случая: в профиле задан статический
    /// challenge и нужен только ответ на него, либо нужны логин и пароль.
    ///
    /// Возвращает false, если сессию остановили. Отмена запроса
    /// пользователем не прерывает сессию: ожидание возобновляется, чтобы
    /// можно было ввести данные повторно.
    bool requestAuth(const std::string& challenge, bool isDynamic, bool wantsResponse) {
        {
            std::lock_guard<std::mutex> lock(mutex);
            authCancelled = false;
            // Учётные данные, переданные заранее, не сбрасываются: сессия
            // могла получить их до того, как сервер запросил ввод.
        }

        SessionEvent event;
        event.kind = SessionEvent::Kind::AuthRequired;
        event.challenge.challenge = challenge;
        event.challenge.isDynamic = isDynamic;
        emit(event);

        while (true) {
            std::unique_lock<std::mutex> lock(mutex);
            credsReady.wait(lock, [this] {
                return pending.valid || authCancelled || stopRequested.load();
            });

            if (stopRequested.load()) {
                return false;
            }
            if (authCancelled) {
                // Пользователь отменил ввод: ждём следующего запроса.
                authCancelled = false;
                pending = PendingCreds{};
                continue;
            }
            if (!pending.valid) {
                return false;
            }
            if (wantsResponse && pending.username.empty() && pending.password.empty() &&
                pending.response.empty()) {
                return false;
            }
            return true;
        }
    }

    /// Основной цикл сессии: подключение, ожидание учётных данных, переподключение.
    ///
    /// На каждую попытку подключения создаётся новый экземпляр ядра: ядро
    /// допускает только один `connect()` на экземпляр клиента.
    void run(bool autologin, std::string staticChallenge) {
        bool haveCreds = autologin;
        // Текст и cookie challenge, запрошенные сервером на прошлой попытке.
        std::string challengeText;
        std::string challengeCookie;
        bool dynamicChallenge = false;

        while (!stopRequested.load()) {
            auto core = createClient();
            if (stopRequested.load()) {
                break;
            }

            // Каждый экземпляр ядра разбирает профиль заново: разбор
            // сохраняется в состоянии ядра и переносить его нельзя.
            std::string errorOut;
            bool parsedAutologin = false;
            std::string parsedStaticChallenge;
            if (!core->evalConfig(config, errorOut, parsedAutologin, parsedStaticChallenge)) {
                SessionEvent event;
                event.kind = SessionEvent::Kind::Error;
                event.message = errorOut;
                emit(event);
                break;
            }

            if (!haveCreds) {
                // Статический challenge из профиля заменяет пароль:
                // в этом случае нужен только ответ на него.
                const bool wantsResponse = !staticChallenge.empty() || dynamicChallenge;
                if (!requestAuth(dynamicChallenge ? challengeText : staticChallenge, dynamicChallenge,
                                 wantsResponse)) {
                    break;
                }

                PendingCreds creds;
                {
                    std::lock_guard<std::mutex> lock(mutex);
                    creds = pending;
                    pending = PendingCreds{};
                }

                openvpn::ClientAPI::ProvideCreds pc;
                pc.username = creds.username;
                pc.password = creds.password;
                pc.response = creds.response;
                pc.dynamicChallengeCookie = challengeCookie;

                const auto status = core->provide_creds(pc);
                if (status.error) {
                    SessionEvent event;
                    event.kind = SessionEvent::Kind::Error;
                    event.message = "ошибка передачи учётных данных: " + status.message;
                    emit(event);
                    break;
                }

                haveCreds = true;
                challengeCookie.clear();
            }

            if (stopRequested.load()) {
                break;
            }

            setState(SessionState::Connecting);

            const auto status = core->connect();

            if (stopRequested.load()) {
                break;
            }

            if (core->dynamicChallengePending()) {
                // Сервер запросил динамический challenge и разорвал сессию:
                // запрашиваем ответ у пользователя и подключаемся заново,
                // передав cookie в provide_creds().
                challengeText = core->dynamicChallengeText();
                challengeCookie = core->dynamicChallengeCookie();
                core->clearDynamicChallenge();
                dynamicChallenge = true;
                haveCreds = false;
                continue;
            }

            if (core->authFailed()) {
                // Сервер отверг учётные данные: повторно запрашиваем ввод.
                core->clearAuthFailed();
                haveCreds = false;
                dynamicChallenge = false;
                challengeText.clear();
                continue;
            }

            if (status.error) {
                SessionEvent event;
                event.kind = SessionEvent::Kind::Error;
                event.message = status.message.empty() ? "ошибка соединения" : status.message;
                emit(event);
            }
            break;
        }

        setState(SessionState::Disconnected);
    }
};

Session::Session(std::string id, std::string profileId)
    : impl_(std::make_unique<Impl>()) {
    impl_->id = std::move(id);
    impl_->profileId = std::move(profileId);
}

Session::~Session() {
    stop();
}

std::string Session::start(const std::string& config, EventSink sink, SessionOptions options) {
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->sink = std::move(sink);
        impl_->state = SessionState::Connecting;
        // Конфигурация приводится к виду, поддерживаемому ядром, до
        // сохранения: дальше она передаётся в ядро как есть.
        impl_->config = normalizeConfig(config);
        if (!options.applySystemDns) {
            // Соединение не должно менять системные DNS-серверы: push-опция
            // с DNS отбрасывается ядром на этапе разбора PUSH_REPLY.
            // Директивы добавляются в начало конфигурации, чтобы их порядок
            // в списке фильтров был приоритетным: первое совпадение
            // выигрывает, и пользовательский `pull-filter accept` не может
            // перебить политику основного соединения.
            impl_->config =
                "pull-filter ignore \"dhcp-option DNS\"\n"
                "pull-filter ignore \"dhcp-option DNS6\"\n"
                "pull-filter ignore \"dns server\"\n" +
                impl_->config;
        }
        impl_->tun = std::move(options.tun);
        impl_->protect = std::move(options.protect);
        impl_->requireSocketProtect = options.requireSocketProtect;
    }

    // Первая проверка профиля: некорректная конфигурация отсекается до
    // запуска фонового потока. Рабочее ядро создаётся отдельно в run(),
    // потому что ядро допускает только одно подключение на экземпляр.
    auto validator = impl_->createClient();

    std::string errorOut;
    bool autologin = false;
    std::string staticChallenge;
    if (!validator->evalConfig(impl_->config, errorOut, autologin, staticChallenge)) {
        SessionEvent event;
        event.kind = SessionEvent::Kind::Error;
        event.message = errorOut;
        impl_->emit(event);
        impl_->setState(SessionState::Error);
        return errorOut;
    }

    impl_->worker = std::thread([this, autologin, staticChallenge]() {
        impl_->run(autologin, staticChallenge);
    });

    return {};
}

void Session::stop() {
    impl_->stopRequested.store(true);

    if (impl_->client) {
        impl_->client->stop();
    }

    impl_->credsReady.notify_all();

    if (impl_->worker.joinable()) {
        impl_->worker.join();
    }
}

SessionState Session::state() const noexcept {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->state;
}

TrafficStats Session::stats() const noexcept {
    if (impl_->client) {
        return impl_->client->readStats();
    }
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->stats;
}

void Session::provideCredentials(const std::string& username, const std::string& password) {
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->pending = PendingCreds{};
        impl_->pending.valid = true;
        impl_->pending.username = username;
        impl_->pending.password = password;
    }
    impl_->credsReady.notify_all();
}

void Session::provideChallengeResponse(const std::string& response) {
    std::shared_ptr<CoreClient> core;
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        core = impl_->client;
    }

    if (core && core->challengeResponsePending()) {
        // Сервер запросил ответ без разрыва сессии (pending auth): ответ
        // уходит по control-каналу, сессия продолжает работу.
        core->postChallengeResponse(response);
        return;
    }

    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->pending = PendingCreds{};
        impl_->pending.valid = true;
        impl_->pending.response = response;
    }
    impl_->credsReady.notify_all();
}

void Session::cancelAuth() {
    {
        std::lock_guard<std::mutex> lock(impl_->mutex);
        impl_->pending = PendingCreds{};
        impl_->authCancelled = true;
    }
    impl_->credsReady.notify_all();
}

} // namespace zae::core
