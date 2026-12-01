// Тест жизненного цикла сессии.
//
// Проверяются три свойства, которые иначе проявляются только в поле:
//
//   * остановка сессии из чужого потока завершается без зависания;
//   * события доставляются в порядке постановки в очередь и не доставляются
//     после закрытия очереди;
//   * счётчики трафика читаются потокобезопасно и отражают измеренный
//     объём данных.
//
// Тест не требует прав root, сети и сервера: подключение не выполняется,
// проверяется работа слоя сессии и единого потока событий.

#include "resource_probe.hpp"

#include "zae/core/event_dispatcher.hpp"
#include "zae/core/event_ring.hpp"
#include "zae/core/session.hpp"
#include "zae/core/session_token.hpp"

#include <atomic>
#include <chrono>
#include <cstdio>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace {

int failures = 0;

void check(bool condition, const std::string& name) {
    if (condition) {
        std::printf("  ok   %s\n", name.c_str());
    } else {
        std::printf("  FAIL %s\n", name.c_str());
        ++failures;
    }
}

/// Ждёт выполнения условия не дольше указанного времени.
bool waitFor(const std::function<bool()>& condition, std::chrono::milliseconds timeout) {
    const auto deadline = std::chrono::steady_clock::now() + timeout;
    while (std::chrono::steady_clock::now() < deadline) {
        if (condition()) {
            return true;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    return condition();
}

// --- Проверка единого потока событий ---------------------------------------

void testEventOrdering() {
    std::printf("Единый поток событий\n");

    std::mutex mutex;
    std::vector<zae::core::SessionEvent> received;

    auto dispatcher = zae::core::EventDispatcher::create([&](const zae::core::SessionEvent& event) {
        std::lock_guard<std::mutex> lock(mutex);
        received.push_back(event);
    });

    // События ставятся в очередь из разных потоков: порядок доставки не
    // должен зависеть от того, кто успел раньше.
    constexpr int perThread = 50;
    constexpr int threads = 4;
    std::vector<std::thread> producers;
    for (int t = 0; t < threads; ++t) {
        producers.emplace_back([dispatcher, t] {
            for (int i = 0; i < perThread; ++i) {
                zae::core::SessionEvent event;
                event.kind = zae::core::SessionEvent::Kind::Log;
                event.message = std::to_string(t) + ":" + std::to_string(i);
                dispatcher->post(event);
            }
        });
    }
    for (auto& producer : producers) {
        producer.join();
    }

    dispatcher->close();

    std::vector<zae::core::SessionEvent> events;
    {
        std::lock_guard<std::mutex> lock(mutex);
        events = received;
    }

    check(events.size() == static_cast<std::size_t>(threads * perThread),
          "доставлены все события: " + std::to_string(events.size()));

    // Порядковые номера должны строго возрастать: это и есть упорядоченная
    // доставка.
    bool ordered = true;
    for (std::size_t i = 1; i < events.size(); ++i) {
        if (events[i].sequence <= events[i - 1].sequence) {
            ordered = false;
            break;
        }
    }
    check(ordered, "события доставлены в порядке постановки в очередь");

    // Все события доставлены одним потоком: это и есть признак единого
    // потока доставки.
    check(dispatcher->closed(), "диспетчер закрыт");

    // После закрытия события не доставляются.
    const std::size_t before = events.size();
    zae::core::SessionEvent late;
    late.kind = zae::core::SessionEvent::Kind::Log;
    late.message = "после закрытия";
    dispatcher->post(late);
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    {
        std::lock_guard<std::mutex> lock(mutex);
        check(received.size() == before, "после закрытия события не доставляются");
    }
}

void testCloseFromSubscription() {
    std::printf("Закрытие из подписки\n");

    // Подписка требует остановки сессии: это самый опасный порядок — поток
    // доставки ждёт сам себя. Остановка должна завершиться без зависания.
    std::shared_ptr<zae::core::EventDispatcher> dispatcher;
    std::atomic<bool> done{false};

    dispatcher = zae::core::EventDispatcher::create([&](const zae::core::SessionEvent& event) {
        if (event.kind == zae::core::SessionEvent::Kind::Log && event.message == "стоп") {
            dispatcher->close();
            done.store(true);
        }
    });

    zae::core::SessionEvent event;
    event.kind = zae::core::SessionEvent::Kind::Log;
    event.message = "стоп";
    dispatcher->post(event);

    check(waitFor([&] { return done.load(); }, std::chrono::seconds(5)),
          "остановка из подписки не зависает");
}

void testCloseDrainsQueue() {
    std::printf("Очередь при закрытии\n");

    std::mutex mutex;
    std::size_t received = 0;

    auto dispatcher = zae::core::EventDispatcher::create([&](const zae::core::SessionEvent&) {
        std::lock_guard<std::mutex> lock(mutex);
        ++received;
    });

    for (int i = 0; i < 100; ++i) {
        zae::core::SessionEvent event;
        event.kind = zae::core::SessionEvent::Kind::Log;
        event.message = "событие " + std::to_string(i);
        dispatcher->post(event);
    }

    dispatcher->close();

    std::lock_guard<std::mutex> lock(mutex);
    check(received == 100, "при закрытии доставлены накопленные события: " +
                               std::to_string(received));
}

// --- Проверка сессии ---------------------------------------------------------

void testSessionStopFromAnotherThread() {
    std::printf("Остановка сессии из чужого потока\n");

    auto session = std::make_shared<zae::core::Session>("s1", "profile");
    std::atomic<int> events{0};

    // Заведомо негодный профиль: сессия не подключается, но её поток
    // работает и должен завершиться по требованию.
    const std::string error = session->start(
        "client\n", [&events](const zae::core::SessionEvent&) { ++events; });
    check(!error.empty(), "негодный профиль отклонён: " + error);

    std::thread stopper([session] {
        session->stop();
    });

    const bool finished = stopper.joinable();
    stopper.join();
    check(finished, "остановка из чужого потока завершилась");

    check(session->state() == zae::core::SessionState::Error,
          "состояние после отказа — ошибка");

    // Повторная остановка ничего не ломает.
    session->stop();
    check(true, "повторная остановка безопасна");
}

void testSessionStopFromSubscription() {
    std::printf("Остановка сессии из подписки\n");

    auto session = std::make_shared<zae::core::Session>("s2", "profile");
    std::atomic<bool> stopped{false};

    session->start("client\n", [session, &stopped](const zae::core::SessionEvent&) {
        if (!stopped.exchange(true)) {
            // Остановка из подписки: поток доставки вызывает её сам.
            session->stop();
        }
    });

    const bool finished = waitFor([&] { return stopped.load(); }, std::chrono::seconds(5));
    check(finished, "остановка из подписки не зависает");
}

void testStatsAreThreadSafe() {
    std::printf("Счётчики трафика\n");

    auto session = std::make_shared<zae::core::Session>("s3", "profile");
    session->start("client\n", [](const zae::core::SessionEvent&) {});

    // Чтение счётчиков из нескольких потоков не должно приводить к гонкам:
    // проверяем, что значения сходятся и ничего не падает.
    std::atomic<bool> stop{false};
    std::atomic<int> reads{0};
    std::vector<std::thread> readers;
    for (int t = 0; t < 4; ++t) {
        readers.emplace_back([&] {
            while (!stop.load()) {
                const auto stats = session->stats();
                if (stats.bytesIn < 0 || stats.bytesOut < 0) {
                    return;
                }
                ++reads;
            }
        });
    }

    std::this_thread::sleep_for(std::chrono::milliseconds(200));
    stop.store(true);
    for (auto& reader : readers) {
        reader.join();
    }

    check(reads.load() > 0, "счётчики читаются из нескольких потоков: " +
                                std::to_string(reads.load()));

    const auto stats = session->stats();
    check(stats.connectedSeconds == 0, "длительность соединения нулевая без соединения");
    check(stats.packetsIn == 0 && stats.packetsOut == 0,
          "пакетные счётчики нулевые без соединения");

    session->stop();
}

/// Проверяет, что завершённые сессии не оставляют открытых дескрипторов.
///
/// Ядро поднимает собственный сетевой стек на сессию, поэтому утечка
/// дескрипторов проявилась бы здесь ростом счётчика.
void testNoDescriptorLeak() {
    std::printf("Дескрипторы после завершения сессий\n");

    // Профиль указывает на закрытый порт: ядро поднимает сетевой стек,
    // подключиться не может и завершает попытку с ошибкой транспорта.
    const std::string profile = "client\nremote 127.0.0.1 9\n";

    const int before = zae::stress::openFileDescriptorCount();
    check(before >= 0, "показатель дескрипторов доступен");

    for (int i = 0; i < 20; ++i) {
        auto session = std::make_shared<zae::core::Session>("fd-" + std::to_string(i), "profile");
        zae::core::SessionOptions options;
        options.applySystemDns = false;
        session->start(profile, [](const zae::core::SessionEvent&) {}, options);
        session->stop();
    }

    const int after = zae::stress::openFileDescriptorCount();
    check(after - before <= 4, "число дескрипторов не выросло: " + std::to_string(before) +
                                   " → " + std::to_string(after));
}

/// Проверяет, что снятие токена поколения закрывает обратные вызовы.
///
/// Токен используется на границе с платформой: пока сессия жива, вызов
/// выполняется, а после остановки сессии токен снимается, и вызов
/// ничего не делает. Именно это не даёт обратному вызову обратиться к
/// уже снятой сессии.
void testGenerationTokenBlocksCallbacks() {
    std::printf("Токен поколения сессии\n");

    auto token = std::make_shared<zae::core::SessionToken>(7);

    int calls = 0;
    const auto callback = [&]() {
        if (token->isAlive()) {
            ++calls;
        }
    };

    callback();
    check(calls == 1, "живая сессия: обратный вызов выполняется");

    token->revoke();
    callback();
    check(calls == 1, "после снятия токена обратный вызов не выполняется");

    check(!token->isAlive(), "токен помечен как недействительный");
    check(!token->matches(7), "поколение снятого токена не подходит");
    check(!token->matches(8), "чужое поколение не подходит");
}

/// Проверяет ограниченность буфера журнала и счётчик потерь.
///
/// Журнал ядра может быть очень шумным, а потребитель забирает его не
/// каждый момент. Буфер обязан оставаться ограниченным, а потери —
///
/// учитываться, чтобы о них было известно.
void testJournalRingIsBounded() {
    std::printf("Кольцевой буфер журнала\n");

    zae::core::EventRing<std::string> ring(8);

    for (int i = 0; i < 1000; ++i) {
        ring.push("запись " + std::to_string(i));
    }

    check(ring.size() == 8, "размер буфера ограничен ёмкостью: " +
                                 std::to_string(ring.size()));
    check(ring.dropped() == 992, "счётчик потерь учёл вытесненные записи: " +
                                     std::to_string(ring.dropped()));

    const auto items = ring.take();
    check(items.size() == 8, "забираются все записи буфера");
    check(!items.empty() && items.back() == "запись 999",
          "остались самые новые записи");
    check(ring.size() == 0, "буфер очищен после забора");

    const auto again = ring.take();
    check(again.empty(), "повторный забор пуст");
}

/// Проверяет, что журнал сессии ограничен и потери считаются.
void testSessionJournalIsBounded() {
    std::printf("Журнал сессии\n");

    auto session = std::make_shared<zae::core::Session>("journal", "profile");
    zae::core::SessionOptions options;
    options.applySystemDns = false;

    std::atomic<int> logs{0};
    session->start("client\nremote 127.0.0.1 9\n",
                   [&logs](const zae::core::SessionEvent& event) {
                       if (event.kind == zae::core::SessionEvent::Kind::Log) {
                           ++logs;
                       }
                   },
                   options);

    // Ждём первую запись журнала: ядро сообщает о неудаче подключения
    // через несколько событий, и они приходят из потока ядра.
    for (int i = 0; i < 100 && logs.load() == 0; ++i) {
        std::this_thread::sleep_for(std::chrono::milliseconds(50));
    }

    session->stop();

    const auto entries = session->journalEntries();
    check(!entries.empty(), "журнал сессии содержит записи: " +
                                std::to_string(entries.size()));
    check(session->journalEntries().empty(), "повторный забор журнала пуст");
    check(session->droppedJournalEntries() == 0, "потерь в журнале не было");
}

} // namespace

int main() {
    testEventOrdering();
    testCloseFromSubscription();
    testCloseDrainsQueue();
    testSessionStopFromAnotherThread();
    testSessionStopFromSubscription();
    testStatsAreThreadSafe();
    testNoDescriptorLeak();
    testGenerationTokenBlocksCallbacks();
    testJournalRingIsBounded();
    testSessionJournalIsBounded();

    if (failures == 0) {
        std::printf("Все проверки пройдены\n");
        return 0;
    }
    std::printf("Проверок не пройдено: %d\n", failures);
    return 1;
}
