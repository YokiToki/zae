// Владелец системного DNS.
//
// Менеджер не меняет состояние системы сам: он решает, кто владеет слотом
// DNS, помнит исходное состояние, а изменения делегирует платформенному
// слою. Так правила владения проверяются в тестах без привилегий.
//
// Правила:
//   * исходное состояние снимается один раз — перед первым применением;
//   * слот DNS принадлежит одному владельцу;
//   * слот, занятый посторонним клиентом, не трогается: ни при применении,
//     ни при восстановлении.

#include "zae/core/dns_manager.hpp"

#include <algorithm>
#include <utility>

namespace zae::core {

const char* toString(DnsOwnership ownership) {
    switch (ownership) {
    case DnsOwnership::Ours:
        return "ours";
    case DnsOwnership::Reset:
        return "reset";
    case DnsOwnership::Foreign:
        return "foreign";
    case DnsOwnership::Unknown:
        break;
    }
    return "unknown";
}

bool sameDnsServers(const std::vector<std::string>& left, const std::vector<std::string>& right) {
    if (left.size() != right.size()) {
        return false;
    }

    std::vector<std::string> sortedLeft = left;
    std::vector<std::string> sortedRight = right;
    std::sort(sortedLeft.begin(), sortedLeft.end());
    std::sort(sortedRight.begin(), sortedRight.end());
    return sortedLeft == sortedRight;
}

struct DnsManager::Impl {
    mutable std::mutex mutex;
    std::shared_ptr<DnsBackend> backend;

    /// Сессия-владелец слота DNS.
    std::string ownerId;

    /// Исходные адреса DNS (снимок до первого изменения).
    std::vector<std::string> snapshot;

    /// Признак того, что снимок снят.
    bool snapshotTaken = false;

    /// Определяет текущее состояние владения слотом.
    DnsOwnership detectOwnership() const {
        if (!backend) {
            return DnsOwnership::Unknown;
        }

        std::string error;
        if (backend->foreignOwnerDetected(&error)) {
            return DnsOwnership::Foreign;
        }

        std::vector<std::string> servers;
        if (!backend->readServers(&servers, &error)) {
            return DnsOwnership::Unknown;
        }
        if (servers.empty()) {
            return DnsOwnership::Reset;
        }
        return DnsOwnership::Ours;
    }
};

DnsManager::DnsManager(std::shared_ptr<DnsBackend> backend)
    : impl_(std::make_unique<Impl>()) {
    impl_->backend = std::move(backend);
}

DnsManager::~DnsManager() = default;

bool DnsManager::apply(const std::string& sessionId,
                        const std::vector<std::string>& servers,
                        DnsOpResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    DnsOpResult local;

    if (servers.empty()) {
        local.error = "список DNS-серверов пуст";
        if (result) {
            *result = local;
        }
        return false;
    }

    // Слот DNS принадлежит одному владельцу: чужой слот не отбирается.
    if (!impl_->ownerId.empty() && impl_->ownerId != sessionId) {
        local.conflict = true;
        local.ownership = impl_->detectOwnership();
        local.error = "системный DNS уже занят соединением " + impl_->ownerId;
        if (result) {
            *result = local;
        }
        return false;
    }

    // Посторонний клиент OpenVPN в слоте DNS: бороться за слот бессмысленно,
    // его настройки не трогаются.
    const DnsOwnership current = impl_->detectOwnership();
    if (current == DnsOwnership::Foreign) {
        local.conflict = true;
        local.ownership = DnsOwnership::Foreign;
        local.error = "слот DNS занят другим клиентом OpenVPN";
        if (result) {
            *result = local;
        }
        return false;
    }

    // Исходное состояние снимается до первого изменения системы.
    if (!impl_->snapshotTaken && impl_->backend) {
        std::string error;
        std::vector<std::string> saved;
        if (impl_->backend->readServers(&saved, &error)) {
            impl_->snapshot = saved;
        }
        impl_->snapshotTaken = true;
    }

    if (impl_->backend) {
        std::string error;
        if (!impl_->backend->writeServers(servers, &error)) {
            local.error = error.empty() ? "не удалось применить DNS" : error;
            local.ownership = current;
            if (result) {
                *result = local;
            }
            return false;
        }
        local.applied = true;
    }

    impl_->ownerId = sessionId;
    local.ok = true;
    local.ownership = DnsOwnership::Ours;
    if (result) {
        *result = local;
    }
    return true;
}

bool DnsManager::release(const std::string& sessionId, DnsOpResult* result) {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    DnsOpResult local;

    if (impl_->ownerId != sessionId) {
        // Чужой слот не трогаем: ниша его не занимала.
        local.ok = true;
        local.ownership = impl_->detectOwnership();
        if (result) {
            *result = local;
        }
        return true;
    }

    const DnsOwnership current = impl_->detectOwnership();
    if (current == DnsOwnership::Foreign) {
        // Конфигурацию забрал посторонний клиент: восстановление не
        // выполняется, чужие настройки не трогаются.
        impl_->ownerId.clear();
        local.conflict = true;
        local.ownership = DnsOwnership::Foreign;
        local.error = "слот DNS занят другим клиентом OpenVPN: настройки не восстановлены";
        if (result) {
            *result = local;
        }
        return false;
    }

    if (impl_->backend) {
        std::string error;
        if (!impl_->backend->writeServers(impl_->snapshot, &error)) {
            local.error = error.empty() ? "не удалось восстановить DNS" : error;
            local.ownership = current;
            if (result) {
                *result = local;
            }
            return false;
        }
        local.applied = true;
    }

    impl_->ownerId.clear();
    local.ok = true;
    local.ownership = DnsOwnership::Reset;
    if (result) {
        *result = local;
    }
    return true;
}

DnsOwnership DnsManager::ownership() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->detectOwnership();
}

std::string DnsManager::owner() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->ownerId;
}

std::vector<std::string> DnsManager::snapshotServers() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->snapshot;
}

bool DnsManager::hasSnapshot() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);
    return impl_->snapshotTaken;
}

std::vector<std::string> DnsManager::currentServers() const {
    std::lock_guard<std::mutex> lock(impl_->mutex);

    std::vector<std::string> servers;
    if (impl_->backend) {
        std::string error;
        impl_->backend->readServers(&servers, &error);
    }
    return servers;
}

} // namespace zae::core
