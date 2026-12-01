// Единый поток событий сессии.
//
// Источники событий работают в разных потоках: ядро вызывает обратные
// вызовы из потока соединения, слой сессии сообщает о состоянии из
// рабочего потока, а внешний код может требовать ввод учётных данных из
// любого потока. Чтобы порядок событий не зависел от того, кто первый
// успел, события ставятся в очередь, а доставляет их один поток.
//
// Гарантии:
//   * доставка в порядке постановки в очередь;
//   * после закрытия события не доставляются: очередь опустошается, поток
//     завершается, новые события отбрасываются;
//   * вызов подписки из любого потока безопасен.
//
// Состояние очереди хранится отдельно от самого диспетчера и живёт
// столько же, сколько поток доставки. Благодаря этому диспетчер можно
// уничтожить прямо из подписки — поток доставки к этому моменту уже
// обрабатывает событие и обращается только к общему состоянию.

#pragma once

#include <condition_variable>
#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <thread>

#include "zae/core/events.hpp"

namespace zae::core {

class EventDispatcher {
  public:
    /// Создаёт диспетчер, который доставляет события подписке.
    ///
    /// Поток доставки запускается сразу: он нужен с самого начала жизни
    /// сессии, а не после первой публикации.
    static std::shared_ptr<EventDispatcher> create(EventSink sink);

    ~EventDispatcher();

    EventDispatcher(const EventDispatcher&) = delete;
    EventDispatcher& operator=(const EventDispatcher&) = delete;

    /// Ставит событие в очередь.
    ///
    /// Потокобезопасно. После закрытия диспетчера событие отбрасывается.
    void post(const SessionEvent& event);

    /// Закрывает диспетчер: доставляет накопленные события и завершает поток.
    ///
    /// Потокобезопасно, повторный вызов ничего не делает. Вызов из потока
    /// доставки не приводит к ожиданию самого себя: поток завершится после
    /// возврата из подписки.
    void close();

    /// Признак того, что диспетчер закрыт.
    bool closed() const;

    /// Число событий, ожидающих доставки.
    std::size_t pending() const;

  private:
    /// Состояние очереди. Живёт вместе с потоком доставки.
    struct State {
        mutable std::mutex mutex;
        std::condition_variable ready;
        EventSink sink;
        std::deque<SessionEvent> queue;
        bool closed = false;
        std::uint64_t nextSequence = 1;
    };

    EventDispatcher();

    /// Цикл доставки потока. Работает только с общим состоянием, поэтому
    /// не зависит от времени жизни самого диспетчера.
    static void run(const std::shared_ptr<State>& state);

    void joinDelivery();

    std::shared_ptr<State> state_;
    std::thread delivery_;
    std::thread::id deliveryId_;
    bool joined_ = false;
};

} // namespace zae::core
