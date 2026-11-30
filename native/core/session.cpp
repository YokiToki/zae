#include "zae/core/session.hpp"

namespace zae::core {

struct Session::Impl {
    std::string id;
    std::string profileId;
    SessionState state = SessionState::Disconnected;
    TrafficStats stats;
    EventSink sink;
};

Session::Session(std::string id, std::string profileId)
    : impl_(std::make_unique<Impl>()) {
    impl_->id = std::move(id);
    impl_->profileId = std::move(profileId);
}

Session::~Session() = default;

void Session::start(const std::string& config, EventSink sink) {
    impl_->sink = std::move(sink);
    impl_->state = SessionState::Connecting;

    if (impl_->sink) {
        SessionEvent event;
        event.kind = SessionEvent::Kind::StateChanged;
        event.state = impl_->state;
        impl_->sink(event);
    }

    // Подключение к ядру OpenVPN 3 Core реализуется в M1:
    // здесь создаётся openvpn::ClientAPI::OpenVPNClient и запускается
    // в отдельном потоке.
    (void)config;
}

void Session::stop() {
    impl_->state = SessionState::Disconnected;

    if (impl_->sink) {
        SessionEvent event;
        event.kind = SessionEvent::Kind::StateChanged;
        event.state = impl_->state;
        impl_->sink(event);
    }
}

SessionState Session::state() const noexcept {
    return impl_->state;
}

TrafficStats Session::stats() const noexcept {
    return impl_->stats;
}

void Session::provideCredentials(const std::string& username, const std::string& password) {
    (void)username;
    (void)password;
}

void Session::provideChallengeResponse(const std::string& response) {
    (void)response;
}

void Session::cancelAuth() {
}

} // namespace zae::core
