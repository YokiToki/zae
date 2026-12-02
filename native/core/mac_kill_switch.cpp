#include "zae/core/mac_kill_switch.hpp"

#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <utility>

#ifdef __APPLE__
#include <sys/stat.h>
#include <unistd.h>
#endif

namespace zae::core {
namespace macpf {
namespace {

/// Имя якоря pf, в который загружаются правила ZAE.
constexpr const char* kDefaultAnchor = "zae";

/// Путь к файлу состояния по умолчанию.
constexpr const char* kDefaultStatePath = "/var/run/zae/killswitch-state";

/// Выполняет команду pfctl и возвращает её вывод.
///
/// Команда передаётся без параметров пользователя, поэтому Shell не
/// используется: вывод команды подставляется в текст команды через
/// popen, а аргументы фиксированы.
bool runCommand(const std::string& command, std::string* output, int* exitCode) {
    FILE* pipe = ::popen(command.c_str(), "r");
    if (pipe == nullptr) {
        if (output) {
            *output = "не удалось запустить команду";
        }
        if (exitCode) {
            *exitCode = -1;
        }
        return false;
    }

    std::string result;
    char buffer[512];
    while (std::fgets(buffer, sizeof(buffer), pipe) != nullptr) {
        result += buffer;
    }

    const int status = ::pclose(pipe);
    if (exitCode) {
        *exitCode = status;
    }
    if (output) {
        *output = result;
    }
    return status == 0;
}

/// Экранирует значение для записи в файл состояния.
std::string escapeValue(const std::string& value) {
    std::string result;
    for (const char symbol : value) {
        if (symbol == '\\' || symbol == '\n' || symbol == '\r') {
            result += '\\';
        }
        result += symbol;
    }
    return result;
}

/// Возвращает значение из файла состояния.
std::string unescapeValue(const std::string& value) {
    std::string result;
    for (std::size_t index = 0; index < value.size(); ++index) {
        if (value[index] == '\\' && index + 1 < value.size()) {
            ++index;
            result += value[index];
            continue;
        }
        result += value[index];
    }
    return result;
}

} // namespace

PfctlBackend::PfctlBackend(std::string pfctlPath, std::string pfConfPath)
    : pfctlPath_(std::move(pfctlPath)), pfConfPath_(std::move(pfConfPath)) {
}

bool PfctlBackend::applyRules(const std::string& anchor, const std::string& rules,
                              std::string* error) {
    // Правила передаются на стандартный ввод pfctl: временный файл не
    // нужен, а содержимое правил не попадает в каталоги, доступные
    // пользователю.
    const std::string command = pfctlPath_ + " -a " + anchor + " -f -";
    FILE* pipe = ::popen(command.c_str(), "w");
    if (pipe == nullptr) {
        if (error) {
            *error = "не удалось запустить pfctl";
        }
        return false;
    }

    const std::size_t written = std::fwrite(rules.data(), 1, rules.size(), pipe);
    const int status = ::pclose(pipe);

    if (written != rules.size() || status != 0) {
        if (error) {
            *error = "pfctl не принял правила (код " + std::to_string(status) + ")";
        }
        return false;
    }

    return true;
}

bool PfctlBackend::clearRules(const std::string& anchor, std::string* error) {
    std::string output;
    int exitCode = 0;
    const std::string command = pfctlPath_ + " -a " + anchor + " -F all";
    if (!runCommand(command, &output, &exitCode)) {
        if (error) {
            *error = "не удалось снять правила pf: " + output;
        }
        return false;
    }
    return true;
}

bool PfctlBackend::available(std::string* error) const {
    std::string output;
    int exitCode = 0;
    // Проверяем доступ к механизму pf: без него правила применить нельзя.
    if (!runCommand(pfctlPath_ + " -s info", &output, &exitCode)) {
        if (error) {
            *error = "механизм pf недоступен: " + output;
        }
        return false;
    }
    return true;
}

bool PfctlBackend::ensureAnchor(const std::string& anchor, std::string* error) {
    // Правила якоря не действуют, пока ни одно правило /etc/pf.conf на
    // якорь не ссылается. Поэтому ссылка добавляется в основной набор
    // правил (последней строкой: в pf действует последнее подошедшее
    // правило) и набор перечитывается.
    const std::string reference = "anchor \"" + anchor + "\"";

    std::ifstream conf(pfConfPath_);
    if (conf) {
        std::string line;
        while (std::getline(conf, line)) {
            std::string trimmed = line;
            const auto begin = trimmed.find_first_not_of(" \t\r");
            if (begin == std::string::npos) {
                continue;
            }
            trimmed = trimmed.substr(begin);
            const auto end = trimmed.find_last_not_of(" \t\r");
            if (end != std::string::npos) {
                trimmed = trimmed.substr(0, end + 1);
            }
            if (trimmed == reference) {
                return true;
            }
        }
    }

    std::ofstream append(pfConfPath_, std::ios::app);
    if (!append) {
        if (error) {
            *error = "не удалось дополнить " + pfConfPath_;
        }
        return false;
    }
    append << "\n# ZAE: сетевая защита (kill switch, блокировка IPv6).\n";
    append << reference << "\n";
    append.close();

    // Набор правил перечитывается: без этого новая ссылка не вступит
    // в силу до следующей перезагрузки.
    std::string output;
    int exitCode = 0;
    if (!runCommand(pfctlPath_ + " -f " + pfConfPath_, &output, &exitCode)) {
        if (error) {
            *error = "не удалось перечитать набор правил pf: " + output;
        }
        return false;
    }

    return true;
}

struct KillSwitch::Impl {
    std::shared_ptr<PfBackend> backend;
    std::string anchor = kDefaultAnchor;
    std::string statePath = kDefaultStatePath;
    KillSwitchState state;
    bool protectionEnabled = true;
};

KillSwitch::KillSwitch(std::shared_ptr<PfBackend> backend, std::string anchor,
                       std::string statePath)
    : impl_(new Impl()) {
    impl_->backend = std::move(backend);
    if (!anchor.empty()) {
        impl_->anchor = std::move(anchor);
    }
    if (!statePath.empty()) {
        impl_->statePath = std::move(statePath);
    }
}

KillSwitch::~KillSwitch() = default;

void KillSwitch::setStateFilePath(const std::string& path) {
    if (!path.empty()) {
        impl_->statePath = path;
    }
}

KillSwitchState KillSwitch::state() const {
    return impl_->state;
}

bool KillSwitch::blocked() const {
    return impl_->state.engaged;
}

bool KillSwitch::armed() const {
    return impl_->state.armed;
}

void KillSwitch::arm(const std::string& sessionId, const std::string& endpointHost,
                     std::uint16_t endpointPort) {
    impl_->state.armed = true;
    impl_->state.engaged = false;
    impl_->state.sessionId = sessionId;
    impl_->state.endpointHost = endpointHost;
    impl_->state.endpointPort = endpointPort;
    impl_->state.tunnel = safety::TunnelHealth::Connecting;
    impl_->state.reason = "защита включена для сессии " + sessionId;

    saveState();
    std::string error;
    if (!apply(&error)) {
        impl_->state.reason += "; правила не применены: " + error;
    }
}

void KillSwitch::setTunnelHealth(safety::TunnelHealth health, const std::string& reason) {
    impl_->state.tunnel = health;

    switch (health) {
    case safety::TunnelHealth::Up:
        // Восстановление соединения: блокировка снимается.
        impl_->state.engaged = false;
        impl_->state.reason = reason.empty() ? "туннель работает" : reason;
        break;
    case safety::TunnelHealth::Lost:
        // Потеря туннеля: включается блокировка.
        impl_->state.engaged = true;
        impl_->state.reason = reason.empty() ? "туннель потерян" : reason;
        break;
    case safety::TunnelHealth::Connecting:
    case safety::TunnelHealth::Down:
        if (impl_->state.engaged) {
            // Пока туннель не восстановился, блокировка остаётся.
            impl_->state.reason =
                reason.empty() ? "ожидание восстановления туннеля" : reason;
        } else {
            impl_->state.reason = reason;
        }
        break;
    }

    saveState();
    std::string error;
    if (!apply(&error)) {
        impl_->state.reason += "; правила не применены: " + error;
    }
}

void KillSwitch::setIpv6Blocked(bool blocked) {
    if (impl_->state.ipv6Blocked == blocked) {
        return;
    }

    impl_->state.ipv6Blocked = blocked;

    saveState();
    std::string error;
    if (!apply(&error)) {
        impl_->state.reason += "; правила не применены: " + error;
    }
}

void KillSwitch::reset(const std::string& reason) {
    impl_->state = KillSwitchState();
    impl_->state.reason = reason;

    removeStateFile();

    std::string error;
    if (!apply(&error)) {
        impl_->state.reason += "; правила не сняты: " + error;
    }
}

bool KillSwitch::apply(std::string* error) {
    if (!impl_->backend) {
        if (error) {
            *error = "механизм pf недоступен";
        }
        return false;
    }

    safety::KillSwitchInput input;
    input.tunnel = impl_->state.tunnel;
    input.armed = impl_->state.armed;
    input.protectionEnabled = impl_->protectionEnabled;
    input.engaged = impl_->state.engaged;
    input.endpointHost = impl_->state.endpointHost;
    input.endpointPort = impl_->state.endpointPort;
    input.endpointKnown = !impl_->state.endpointHost.empty();

    const auto decision = safety::decideKillSwitch(input);

    safety::PfRulesInput rulesInput;
    rulesInput.blockTraffic = decision.blockTraffic;
    rulesInput.blockDns = decision.blockDns;
    rulesInput.blockIpv6 = impl_->state.ipv6Blocked;
    rulesInput.allowEndpoint = decision.allowEndpoint;
    rulesInput.endpointHost = decision.endpointHost;
    rulesInput.endpointPort = decision.endpointPort;

    const std::string rules = safety::buildPfRules(rulesInput);

    // Пустой набор правил означает «ничего не ограничивать»: якорь
    // очищается, иначе старые правила продолжали бы действовать.
    const bool hasRules = rulesInput.blockTraffic || rulesInput.blockDns ||
                          rulesInput.blockIpv6 || rulesInput.allowEndpoint;
    if (!hasRules) {
        if (!impl_->backend->clearRules(impl_->anchor, error)) {
            return false;
        }
        return true;
    }

    // Якорь должен быть объявлен в основном наборе правил: иначе pf не
    // будет оценивать загруженные в него правила.
    if (!impl_->backend->ensureAnchor(impl_->anchor, error)) {
        return false;
    }

    return impl_->backend->applyRules(impl_->anchor, rules, error);
}

bool KillSwitch::restoreFromStateFile(std::string* error) {
    KillSwitchState saved;
    if (!loadState(&saved)) {
        return false;
    }

    impl_->state = saved;

    if (!saved.engaged) {
        // Помощник завершился, когда туннель ещё работал: блокировки не
        // было, значит, оставшиеся правила (например, блокировка IPv6)
        // нужно снять.
        impl_->state.armed = false;
        impl_->state.ipv6Blocked = false;
        impl_->state.tunnel = safety::TunnelHealth::Down;
        removeStateFile();

        std::string applyError;
        if (!apply(&applyError) && error) {
            *error = applyError;
        }
        return true;
    }

    // Блокировка была включена: пользователь не отключался, значит,
    // трафик должен остаться заблокированным до восстановления.
    std::string applyError;
    if (!apply(&applyError)) {
        if (error) {
            *error = applyError;
        }
        return false;
    }

    return true;
}

void KillSwitch::saveState() const {
    if (impl_->statePath.empty()) {
        return;
    }

    std::ofstream file(impl_->statePath, std::ios::trunc);
    if (!file) {
        return;
    }

    file << "armed=" << (impl_->state.armed ? "1" : "0") << "\n";
    file << "engaged=" << (impl_->state.engaged ? "1" : "0") << "\n";
    file << "ipv6=" << (impl_->state.ipv6Blocked ? "1" : "0") << "\n";
    file << "tunnel=" << static_cast<int>(impl_->state.tunnel) << "\n";
    file << "session=" << escapeValue(impl_->state.sessionId) << "\n";
    file << "endpoint=" << escapeValue(impl_->state.endpointHost) << "\n";
    file << "port=" << impl_->state.endpointPort << "\n";
}

void KillSwitch::removeStateFile() const {
    if (impl_->statePath.empty()) {
        return;
    }
    std::remove(impl_->statePath.c_str());
}

bool KillSwitch::loadState(KillSwitchState* state) const {
    if (state == nullptr || impl_->statePath.empty()) {
        return false;
    }

    std::ifstream file(impl_->statePath);
    if (!file) {
        return false;
    }

    KillSwitchState result;
    std::string line;
    bool found = false;

    while (std::getline(file, line)) {
        const auto separator = line.find('=');
        if (separator == std::string::npos) {
            continue;
        }

        const std::string key = line.substr(0, separator);
        const std::string value = line.substr(separator + 1);
        found = true;

        if (key == "armed") {
            result.armed = (value == "1");
        } else if (key == "engaged") {
            result.engaged = (value == "1");
        } else if (key == "ipv6") {
            result.ipv6Blocked = (value == "1");
        } else if (key == "tunnel") {
            try {
                result.tunnel =
                    static_cast<safety::TunnelHealth>(std::stoi(value));
            } catch (const std::exception&) {
                result.tunnel = safety::TunnelHealth::Down;
            }
        } else if (key == "session") {
            result.sessionId = unescapeValue(value);
        } else if (key == "endpoint") {
            result.endpointHost = unescapeValue(value);
        } else if (key == "port") {
            try {
                result.endpointPort =
                    static_cast<std::uint16_t>(std::stoul(value));
            } catch (const std::exception&) {
                result.endpointPort = 0;
            }
        }
    }

    if (!found) {
        return false;
    }

    *state = result;
    return true;
}

} // namespace macpf
} // namespace zae::core
