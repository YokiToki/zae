// Ограниченный кольцевой буфер событий.
//
// Журнал ядра может быть очень шумным, а потребитель (Kotlin, UI или
// привилегированный помощник) опрашивает очередь не каждый момент.
// Неограниченная очередь в такой ситуации растёт без предела: память
// процесса растёт вместе с журналом.
//
// Буфер ограничен по числу записей. При переполнении самая старая запись
// вытесняется, а счётчик потерь увеличивается: потеря видна, и её можно
// показать пользователю.
//
// Обратное давление здесь выражается в том, что буфер никогда не растёт
// сверх предела. Ждать свободного места нельзя: производителем событий
// служит поток ядра, а его блокировка остановила бы сам туннель.

#pragma once

#include <cstddef>
#include <deque>
#include <mutex>
#include <utility>
#include <vector>

namespace zae::core {

/// Кольцевой буфер событий с ограничением по числу записей.
template <typename T>
class EventRing {
  public:
    /// Ёмкость буфера по умолчанию.
    static constexpr std::size_t kDefaultCapacity = 256;

    explicit EventRing(std::size_t capacity = kDefaultCapacity)
        : capacity_(capacity == 0 ? 1 : capacity) {}

    /// Кладёт запись в буфер.
    ///
    /// Если буфер полон, вытесняется самая старая запись, а счётчик потерь
    /// увеличивается. Возвращает true, если запись помещена без потерь.
    bool push(T value) {
        std::lock_guard<std::mutex> lock(mutex_);
        if (queue_.size() >= capacity_) {
            queue_.pop_front();
            ++dropped_;
            queue_.push_back(std::move(value));
            return false;
        }
        queue_.push_back(std::move(value));
        return true;
    }

    /// Забирает накопленные записи и очищает буфер.
    std::vector<T> take() {
        std::lock_guard<std::mutex> lock(mutex_);
        std::vector<T> result;
        result.reserve(queue_.size());
        for (auto& item : queue_) {
            result.push_back(std::move(item));
        }
        queue_.clear();
        return result;
    }

    /// Число записей, потерянных из-за переполнения.
    std::uint64_t dropped() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return dropped_;
    }

    /// Текущее число записей в буфере.
    std::size_t size() const {
        std::lock_guard<std::mutex> lock(mutex_);
        return queue_.size();
    }

    /// Ёмкость буфера.
    std::size_t capacity() const { return capacity_; }

  private:
    mutable std::mutex mutex_;
    std::deque<T> queue_;
    std::size_t capacity_;
    std::uint64_t dropped_ = 0;
};

} // namespace zae::core
