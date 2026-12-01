#include "zae/core/event_dispatcher.hpp"

#include <utility>

namespace zae::core {

std::shared_ptr<EventDispatcher> EventDispatcher::create(EventSink sink) {
    auto dispatcher = std::shared_ptr<EventDispatcher>(new EventDispatcher());
    // Поток доставки держит общее состояние, а не сам диспетчер: поэтому
    // диспетчер можно уничтожить из подписки, не оборвав доставку.
    dispatcher->state_->sink = std::move(sink);
    dispatcher->delivery_ = std::thread([state = dispatcher->state_] { run(state); });
    dispatcher->deliveryId_ = dispatcher->delivery_.get_id();
    return dispatcher;
}

EventDispatcher::EventDispatcher() : state_(std::make_shared<State>()) {}

EventDispatcher::~EventDispatcher() {
    close();
    joinDelivery();
}

void EventDispatcher::post(const SessionEvent& event) {
    {
        std::lock_guard<std::mutex> lock(state_->mutex);
        if (state_->closed) {
            // После закрытия события не доставляются.
            return;
        }
        SessionEvent copy = event;
        copy.sequence = state_->nextSequence++;
        state_->queue.push_back(std::move(copy));
    }
    state_->ready.notify_one();
}

void EventDispatcher::close() {
    {
        std::lock_guard<std::mutex> lock(state_->mutex);
        if (state_->closed) {
            return;
        }
        state_->closed = true;
    }
    state_->ready.notify_all();
    joinDelivery();
}

bool EventDispatcher::closed() const {
    std::lock_guard<std::mutex> lock(state_->mutex);
    return state_->closed;
}

std::size_t EventDispatcher::pending() const {
    std::lock_guard<std::mutex> lock(state_->mutex);
    return state_->queue.size();
}

void EventDispatcher::joinDelivery() {
    if (!delivery_.joinable()) {
        return;
    }
    if (delivery_.get_id() == std::this_thread::get_id()) {
        // Вызов из потока доставки: ждать самого себя нельзя. Поток
        // завершится после возврата из подписки.
        delivery_.detach();
        joined_ = true;
        return;
    }
    delivery_.join();
    joined_ = true;
}

void EventDispatcher::run(const std::shared_ptr<State>& state) {
    while (true) {
        SessionEvent event;
        EventSink sink;
        {
            std::unique_lock<std::mutex> lock(state->mutex);
            state->ready.wait(lock, [&state] { return state->closed || !state->queue.empty(); });
            if (state->queue.empty()) {
                // Очередь пуста и диспетчер закрыт: доставка окончена.
                return;
            }
            event = std::move(state->queue.front());
            state->queue.pop_front();
            sink = state->sink;
        }

        // Подписка вызывается вне блокировки: она может обращаться к сессии,
        // в том числе требовать её остановки.
        //
        // Исключение из подписки не должно рвать поток доставки: события
        // продолжают доставляться, а ошибка остаётся у вызывающего кода.
        if (sink) {
            try {
                sink(event);
            } catch (...) {
                // Подписка — внешний код: его сбой не должен останавливать
                // доставку событий сессии.
            }
        }
    }
}

} // namespace zae::core
