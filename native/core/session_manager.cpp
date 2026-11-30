#include "zae/core/session_manager.hpp"

#include <atomic>

namespace zae::core {

struct SessionManager::Impl {
    std::map<std::string, std::unique_ptr<Session>> sessions;
    std::atomic<std::uint64_t> counter{0};
};

SessionManager::SessionManager()
    : impl_(std::make_unique<Impl>()) {
}

SessionManager::~SessionManager() = default;

std::string SessionManager::createSession(const std::string& profileId,
                                          const std::string& config,
                                          EventSink sink) {
    const auto index = impl_->counter.fetch_add(1);
    const auto id = "session-" + std::to_string(index);

    auto session = std::make_unique<Session>(id, profileId);
    impl_->sessions.emplace(id, std::move(session));
    impl_->sessions.at(id)->start(config, std::move(sink));

    return id;
}

void SessionManager::stopSession(const std::string& sessionId) {
    const auto it = impl_->sessions.find(sessionId);
    if (it == impl_->sessions.end()) {
        return;
    }
    it->second->stop();
    impl_->sessions.erase(it);
}

void SessionManager::stopAll() {
    for (auto& [id, session] : impl_->sessions) {
        session->stop();
    }
    impl_->sessions.clear();
}

std::vector<SessionState> SessionManager::sessionStates() const {
    std::vector<SessionState> states;
    states.reserve(impl_->sessions.size());
    for (const auto& [id, session] : impl_->sessions) {
        states.push_back(session->state());
    }
    return states;
}

} // namespace zae::core
