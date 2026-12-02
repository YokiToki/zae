// JNI-обвязка ZAE для Android.
//
// Слой отдаёт Kotlin-стороне четыре вещи:
//   * управление сессиями (создать, остановить, ответить на запрос
//     учётных данных);
//   * очередь событий, которую Kotlin опрашивает фоновым корутином;
//   * обратный вызов protect(fd) — ядро просит исключить транспортный
//     сокет из маршрутизации через сам VPN;
//   * создание тун-интерфейса по конфигурации, которую разобрало ядро.
//
// Последний пункт — ключевой. Ядро OpenVPN 3 Core получает и разбирает
// push-опции сервера, а платформенный адаптер применяет полученные
// настройки к операционной системе. Разбор push-опций целиком лежит на
// ядре: когда сервер прислал адреса, маршруты и DNS, ядро вызывает
// tun_builder_establish(), и только тогда платформенный слой создаёт
// интерфейс. Поэтому Android получает адреса, маршруты и DNS не из
// intent-дополнений, а из разбора ядра.
//
// Обратные вызовы выполняются из потока ядра, который не привязан к JVM,
// поэтому перед вызовом Java поток присоединяется к JVM через
// AttachCurrentThread и отсоединяется после вызова.

#include <jni.h>

#include <android/log.h>

#include <atomic>
#include <cstdint>
#include <chrono>
#include <map>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <type_traits>
#include <vector>

#include <unistd.h>

#include "zae/core/event_ring.hpp"
#include "zae/core/session_manager.hpp"
#include "zae/core/session_token.hpp"
#include "zae/core/tunnel_config.hpp"

namespace jni {
/// Ссылка на JVM, сохранённая в JNI_OnLoad.
JavaVM* g_vm = nullptr;
} // namespace jni

namespace {

constexpr char kLogTag[] = "zae-jni";

/// Ёмкость очереди событий сессии.
///
/// События опрашиваются из Kotlin фоновой корутиной, которая может
/// отставать. Неограниченная очередь тогда росла бы без предела, поэтому
/// она ограничена: при переполнении вытесняется самая старая запись, а
/// число потерь сообщается отдельно.
constexpr std::size_t kEventQueueCapacity = 512;

/// Очередь событий сессии, опрашиваемая из Kotlin.
struct EventQueue {
    zae::core::EventRing<std::string> items{kEventQueueCapacity};
};

/// Реестр сессий и их очередей событий.
struct Registry {
    std::mutex mutex;
    zae::core::SessionManager manager;
    std::map<std::string, std::shared_ptr<EventQueue>> queues;

    /// Токены поколений сессий.
    ///
    /// Токен снимается до остановки сессии: обратные вызовы, которые ещё
    /// летят из потока ядра, после этого не обращаются к платформе.
    std::map<std::string, zae::core::SessionTokenRef> tokens;

    /// Счётчик поколений.
    std::uint64_t nextGeneration = 1;
};

Registry& registry() {
    static Registry instance;
    // На Android DNS задаётся каждому VPN-интерфейсу отдельно: общего
    // слота системного DNS в системе нет.
    instance.manager.setGlobalDnsSlot(false);
    return instance;
}

/// Глобальная ссылка на класс Kotlin, из которого вызывается protect(fd).
jclass g_protectClass = nullptr;
jmethodID g_protectMethod = nullptr;
jmethodID g_protectReadyMethod = nullptr;
jmethodID g_tunnelMethod = nullptr;

/// Присоединяет текущий поток к JVM, если он ещё не присоединён.
///
/// Возвращает true, если поток был присоединён этой функцией (тогда
/// вызывающий обязан вызвать detach).
bool attachThread(JNIEnv** env) {
    void* raw = nullptr;
    if (jni::g_vm->GetEnv(&raw, JNI_VERSION_1_6) == JNI_OK) {
        *env = static_cast<JNIEnv*>(raw);
        return false;
    }
    if (jni::g_vm->AttachCurrentThread(env, nullptr) != JNI_OK) {
        return false;
    }
    return true;
}

/// Закодировать событие сессии в строку для передачи в Kotlin.
///
/// Формат: kind|state|isDynamic|challenge|message
std::string encodeEvent(const zae::core::SessionEvent& event) {
    std::string result;
    result += std::to_string(static_cast<int>(event.kind));
    result += '|';
    result += std::to_string(static_cast<int>(event.state));
    result += '|';
    result += event.challenge.isDynamic ? '1' : '0';
    result += '|';
    result += event.challenge.challenge;
    result += '|';
    result += event.message;
    return result;
}

/// Создаёт токен поколения сессии.
zae::core::SessionTokenRef newToken() {
    std::lock_guard<std::mutex> lock(registry().mutex);
    auto token = std::make_shared<zae::core::SessionToken>(registry().nextGeneration++);
    return token;
}

/// Проверяет, что сессия ещё существует.
///
/// Вызывается обратными вызовами перед обращением к JVM: после остановки
/// сессии токен снят, и вызов возвращает false.
bool tokenAlive(const zae::core::SessionTokenRef& token) {
    return token && token->isAlive();
}

/// Пишет строку в системный журнал Android.
void logInfo(const std::string& message) {
    __android_log_print(ANDROID_LOG_INFO, kLogTag, "%s", message.c_str());
}

/// Готовность платформенного слоя: сервис VPN жив и может защищать сокеты.
bool protectionReady() {
    if (!g_protectClass || !g_protectReadyMethod) {
        return false;
    }

    JNIEnv* env = nullptr;
    const bool attached = attachThread(&env);
    if (!env) {
        return false;
    }

    const jboolean ready = env->CallStaticBooleanMethod(g_protectClass, g_protectReadyMethod);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    if (attached) {
        jni::g_vm->DetachCurrentThread();
    }
    return ready == JNI_TRUE;
}

/// Защищает дескриптор транспортного сокета от маршрутизации через VPN.
///
/// Возвращает false, если защита не удалась. Ошибка не fatal: транспортный
/// сокет создаётся ядром раньше тун-интерфейса, и на этом этапе система
/// может отказать. Повторная защита выполняется сразу после создания
/// интерфейса, когда защита гарантированно доступна.
bool protectSocket(int fd) {
    if (!g_protectClass || !g_protectMethod) {
        return false;
    }

    JNIEnv* env = nullptr;
    const bool attached = attachThread(&env);
    if (!env) {
        return false;
    }

    const jboolean result = env->CallStaticBooleanMethod(g_protectClass, g_protectMethod, fd);
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    if (attached) {
        jni::g_vm->DetachCurrentThread();
    }
    return result == JNI_TRUE;
}

/// Тун-интерфейс Android.
///
/// Ядро разбирает push-опции и передаёт их в establishConfig(). Адаптер
/// переносит их в платформенно-нейтральную форму, сериализует в JSON и
/// просит Kotlin собрать интерфейс через VpnService.Builder.
class AndroidTunProvider final : public zae::core::TunProvider {
  public:
    AndroidTunProvider(std::shared_ptr<std::atomic<int>> transportSocket,
                       zae::core::SessionTokenRef token)
        : transportSocket_(std::move(transportSocket)), token_(std::move(token)) {}

    /// Создаёт интерфейс по конфигурации, разобранной ядром.
    ///
    /// Возвращает дескриптор интерфейса или -1 при ошибке; в error записывается
    /// описание причины.
    int establishConfig(openvpn::TunBuilderCapture& capture, std::string* error) override {
        if (!tokenAlive(token_)) {
            // Сессия остановлена, пока ядро разбирало push-опции: создавать
            // интерфейс уже не нужно, а обращение к платформе было бы
            // обращением к уже снятой сессии.
            if (error) {
                *error = "сессия остановлена до создания тун-интерфейса";
            }
            return -1;
        }

        zae::core::EffectiveTunnelConfig config;
        if (!zae::core::effectiveTunnelConfig(capture, config, error)) {
            return -1;
        }

        logInfo("эффективная конфигурация туннеля: " + config.describe());

        const std::string json = zae::core::effectiveTunnelConfigToJson(config);
        const int fd = createInterface(json, error);
        if (fd < 0) {
            return -1;
        }

        // Транспортный сокет ядро создало раньше интерфейса: на тот момент
        // защита могла не сработать. Повторяем её сейчас, когда интерфейс
        // существует. Без этого пакеты сервера ушли бы в собственный туннель.
        const int transport = transportSocket_ ? transportSocket_->load() : -1;
        if (transport >= 0 && tokenAlive(token_)) {
            if (!protectSocket(transport)) {
                ::close(fd);
                if (error) {
                    *error = "не удалось исключить транспортный сокет из маршрутизации через VPN";
                }
                return -1;
            }
        }

        return fd;
    }

    /// Освобождает интерфейс, если он ещё не был передан ядру.
    ///
    /// Дескриптор, переданный ядру, закрывает само ядро: в режиме NO_RETAIN
    /// он переходит в ScopedFD ядра, поэтому закрывать его здесь нельзя —
    /// получится двойное закрытие. Путь до передачи ядру (ошибка создания
    /// интерфейса) закрывается на стороне провайдера.
    void teardown() noexcept override {}

  private:
    /// Просит Kotlin создать интерфейс по конфигурации в JSON.
    int createInterface(const std::string& json, std::string* error) {
        if (!tokenAlive(token_)) {
            if (error) {
                *error = "сессия остановлена: тун-интерфейс не создаётся";
            }
            return -1;
        }

        if (!g_protectClass || !g_tunnelMethod) {
            if (error) {
                *error = "платформенный слой Android не инициализирован";
            }
            return -1;
        }

        JNIEnv* env = nullptr;
        const bool attached = attachThread(&env);
        if (!env) {
            if (error) {
                *error = "не удалось подключить поток ядра к JVM";
            }
            return -1;
        }

        jstring payload = env->NewStringUTF(json.c_str());
        const jint fd = env->CallStaticIntMethod(g_protectClass, g_tunnelMethod, payload);
        if (env->ExceptionCheck()) {
            env->ExceptionDescribe();
            env->ExceptionClear();
            env->DeleteLocalRef(payload);
            if (attached) {
                jni::g_vm->DetachCurrentThread();
            }
            if (error) {
                *error = "платформенный слой Android не смог создать тун-интерфейс";
            }
            return -1;
        }
        env->DeleteLocalRef(payload);
        if (attached) {
            jni::g_vm->DetachCurrentThread();
        }

        if (fd < 0) {
            if (error) {
                *error = "платформенный слой Android не смог создать тун-интерфейс";
            }
            return -1;
        }
        return static_cast<int>(fd);
    }

    /// Дескриптор транспортного сокета текущей сессии.
    std::shared_ptr<std::atomic<int>> transportSocket_;

    /// Токен поколения сессии: после снятия токена обращения к платформе
    /// запрещены.
    zae::core::SessionTokenRef token_;
};

} // namespace

/// Бросает в Java исключение с указанным текстом.
///
/// Текст ошибки переносится полностью: иначе причина сбоя теряется на
/// границе языков и в Kotlin остаётся только «что-то пошло не так».
void throwJava(JNIEnv* env, const char* className, const std::string& message) {
    // Исключение, уже ожидающее в JVM, мешает бросить новое: сначала
    // снимаем его, чтобы не потерять исходную причину в цепочке.
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
    }
    jclass clazz = env->FindClass(className);
    if (clazz == nullptr) {
        env->ExceptionClear();
        clazz = env->FindClass("java/lang/RuntimeException");
        if (clazz == nullptr) {
            env->ExceptionClear();
            return;
        }
    }
    env->ThrowNew(clazz, message.c_str());
    env->DeleteLocalRef(clazz);
}

/// Выполняет тело функции и переводит исключение C++ в исключение Java.
///
/// Исключение, дошедшее до границы JNI, иначе привело бы к аварийному
/// завершению процесса: JVM не может продолжить вызов, внутри которого
/// C++ бросил исключение.
template <typename Fn>
auto guarded(JNIEnv* env, Fn&& body) -> decltype(body()) {
    using Result = decltype(body());
    try {
        return body();
    } catch (const std::exception& error) {
        throwJava(env, "java/lang/RuntimeException",
                  std::string("ошибка нативного слоя: ") + error.what());
    } catch (...) {
        throwJava(env, "java/lang/RuntimeException",
                  "ошибка нативного слоя: неизвестное исключение");
    }
    if constexpr (std::is_void_v<Result>) {
        return;
    } else {
        return Result{};
    }
}

/// Строка JVM, освобождаемая автоматически.
///
/// Освобождение происходит при выходе из области видимости, в том числе
/// при исключении: иначе строка осталась бы висеть в JVM после сбоя.
class JniChars {
  public:
    JniChars(JNIEnv* env, jstring value) : env_(env), value_(value) {
        if (value_ == nullptr) {
            return;
        }
        chars_ = env_->GetStringUTFChars(value_, nullptr);
        if (chars_ == nullptr) {
            throw std::runtime_error("не удалось получить строку из JVM");
        }
    }

    ~JniChars() {
        if (chars_ != nullptr) {
            env_->ReleaseStringUTFChars(value_, chars_);
        }
    }

    JniChars(const JniChars&) = delete;
    JniChars& operator=(const JniChars&) = delete;

    /// Текст строки.
    std::string str() const { return chars_ ? std::string(chars_) : std::string(); }

  private:
    JNIEnv* env_;
    jstring value_;
    const char* chars_ = nullptr;
};

extern "C" {

JNIEXPORT jstring JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_nativeVersion(JNIEnv* env, jclass) {
    return guarded(env, [&env]() -> jstring { return env->NewStringUTF("0.1.0"); });
}

JNIEXPORT jstring JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_createSession(JNIEnv* env, jclass,
                                                               jstring profileId,
                                                               jstring config,
                                                               jint maxAuthAttempts) {
    return guarded(env, [&]() -> jstring {
        const JniChars profile(env, profileId);
        const JniChars configuration(env, config);

        auto queue = std::make_shared<EventQueue>();

        // Токен поколения сессии: обратные вызовы ядра проверяют его перед
        // обращением к платформе, поэтому после остановки сессии они
        // ничего не делают.
        auto token = newToken();

        // Дескриптор транспортного сокета, который ядро попросит защитить.
        auto transportSocket = std::make_shared<std::atomic<int>>(-1);

        zae::core::SessionOptions options;
        // На Android транспортный сокет обязан быть исключён из маршрутизации
        // через сам VPN, иначе соединение с сервером не установится.
        options.requireSocketProtect = true;
        // Предел числа неудачных попыток аутентификации: после исчерпания
        // сессия завершается, а не крутится в ожидании нового пароля.
        options.maxAuthAttempts = maxAuthAttempts > 0 ? maxAuthAttempts : 0;

        // Защита транспортных сокетов: ядро вызывает обратный вызов из своего
        // потока, поэтому здесь обращаемся к Kotlin через JNI.
        //
        // Транспортный сокет ядро создаёт раньше тун-интерфейса, поэтому сразу
        // после старта сервиса защита может ещё не работать. Делаем несколько
        // попыток с паузой; если защита так и не удалась, соединение падает —
        // незащищённый сокет ушёл бы в свой туннель.
        options.protect = [transportSocket, token](int fd, const std::string& remote,
                                                   bool ipv6) -> bool {
            (void)remote;
            (void)ipv6;

            if (!tokenAlive(token)) {
                // Сессия остановлена: защищать сокет уже нечего.
                return false;
            }

            transportSocket->store(fd);

            for (int attempt = 0; attempt < 20; ++attempt) {
                if (protectionReady() && protectSocket(fd)) {
                    return true;
                }
                std::this_thread::sleep_for(std::chrono::milliseconds(100));
            }

            logInfo("не удалось защитить транспортный сокет от маршрутизации через VPN");
            return false;
        };

        // Интерфейс создаёт платформенный слой по конфигурации ядра.
        options.tun = std::make_shared<AndroidTunProvider>(transportSocket, token);

        std::string id;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            id = registry().manager.createSession(
                profile.str(), configuration.str(),
                [queue, token](const zae::core::SessionEvent& event) {
                    if (!tokenAlive(token)) {
                        // Сессия остановлена: события больше не интересуют.
                        return;
                    }
                    queue->items.push(encodeEvent(event));
                },
                std::move(options));
            registry().queues.emplace(id, queue);
            registry().tokens.emplace(id, token);
        }

        return env->NewStringUTF(id.c_str());
    });
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_stopSession(JNIEnv* env, jclass,
                                                             jstring sessionId) {
    guarded(env, [&]() -> void {
        const JniChars id(env, sessionId);

        // Токен снимается до остановки сессии: обратные вызовы, которые ещё
        // летят из потока ядра, после этого не обращаются к платформе.
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            const auto it = registry().tokens.find(id.str());
            if (it != registry().tokens.end()) {
                it->second->revoke();
                registry().tokens.erase(it);
            }
            registry().queues.erase(id.str());
        }

        // Остановка блокируется до завершения потока подключения, поэтому
        // выполняется вне мьютека реестра.
        registry().manager.stopSession(id.str());
    });
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_provideCredentials(JNIEnv* env, jclass,
                                                                   jstring sessionId,
                                                                   jstring username,
                                                                   jstring password) {
    guarded(env, [&]() -> void {
        const JniChars id(env, sessionId);
        const JniChars user(env, username);
        const JniChars secret(env, password);

        std::shared_ptr<zae::core::Session> session;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            session = registry().manager.session(id.str());
        }

        if (session) {
            session->provideCredentials(user.str(), secret.str());
        }
    });
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_provideChallengeResponse(JNIEnv* env, jclass,
                                                                         jstring sessionId,
                                                                         jstring response) {
    guarded(env, [&]() -> void {
        const JniChars id(env, sessionId);
        const JniChars answer(env, response);

        std::shared_ptr<zae::core::Session> session;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            session = registry().manager.session(id.str());
        }

        if (session) {
            session->provideChallengeResponse(answer.str());
        }
    });
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_cancelAuth(JNIEnv* env, jclass,
                                                           jstring sessionId) {
    guarded(env, [&]() -> void {
        const JniChars id(env, sessionId);

        std::shared_ptr<zae::core::Session> session;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            session = registry().manager.session(id.str());
        }

        if (session) {
            session->cancelAuth();
        }
    });
}

JNIEXPORT jint JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_sessionState(JNIEnv* env, jclass,
                                                              jstring sessionId) {
    return guarded(env, [&]() -> jint {
        const JniChars id(env, sessionId);

        std::shared_ptr<zae::core::Session> session;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            session = registry().manager.session(id.str());
        }

        const auto state = session ? session->state() : zae::core::SessionState::Disconnected;
        return static_cast<jint>(state);
    });
}

JNIEXPORT jlongArray JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_sessionStats(JNIEnv* env, jclass,
                                                             jstring sessionId) {
    return guarded(env, [&]() -> jlongArray {
        const JniChars id(env, sessionId);

        std::shared_ptr<zae::core::Session> session;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            session = registry().manager.session(id.str());
        }

        const auto stats = session ? session->stats() : zae::core::TrafficStats{};

        // Порядок значений: входящие байты, исходящие байты, входящие пакеты,
        // исходящие пакеты, длительность соединения в секундах.
        const jlong values[5] = {static_cast<jlong>(stats.bytesIn),
                                 static_cast<jlong>(stats.bytesOut),
                                 static_cast<jlong>(stats.packetsIn),
                                 static_cast<jlong>(stats.packetsOut),
                                 static_cast<jlong>(stats.connectedSeconds)};
        jlongArray result = env->NewLongArray(5);
        if (result == nullptr) {
            return nullptr;
        }
        env->SetLongArrayRegion(result, 0, 5, values);
        return result;
    });
}

JNIEXPORT jlongArray JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_sessionTransportStats(JNIEnv* env, jclass,
                                                                      jstring sessionId) {
    return guarded(env, [&]() -> jlongArray {
        const JniChars id(env, sessionId);

        std::shared_ptr<zae::core::Session> session;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            session = registry().manager.session(id.str());
        }

        const auto stats = session ? session->transportStats() : zae::core::TransportStats{};

        // Порядок значений: входящие байты, исходящие байты, входящие пакеты,
        // исходящие пакеты, миллисекунды с последнего пакета сервера.
        // Последнее значение отрицательное, пока сервер не прислал ни одного
        // пакета либо ядро не может его определить.
        const jlong values[5] = {static_cast<jlong>(stats.bytesIn),
                                 static_cast<jlong>(stats.bytesOut),
                                 static_cast<jlong>(stats.packetsIn),
                                 static_cast<jlong>(stats.packetsOut),
                                 static_cast<jlong>(stats.idleMillis)};
        jlongArray result = env->NewLongArray(5);
        if (result == nullptr) {
            return nullptr;
        }
        env->SetLongArrayRegion(result, 0, 5, values);
        return result;
    });
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_pollEvents(JNIEnv* env, jclass,
                                                            jstring sessionId) {
    return guarded(env, [&]() -> jobjectArray {
        const JniChars id(env, sessionId);

        std::shared_ptr<EventQueue> queue;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            const auto it = registry().queues.find(id.str());
            if (it != registry().queues.end()) {
                queue = it->second;
            }
        }

        std::vector<std::string> events;
        if (queue) {
            events = queue->items.take();
        }

        jclass stringClass = env->FindClass("java/lang/String");
        if (stringClass == nullptr) {
            env->ExceptionClear();
            return nullptr;
        }
        jobjectArray result = env->NewObjectArray(static_cast<jsize>(events.size()), stringClass,
                                                  nullptr);
        for (jsize i = 0; i < static_cast<jsize>(events.size()); ++i) {
            jstring item = env->NewStringUTF(events[static_cast<size_t>(i)].c_str());
            env->SetObjectArrayElement(result, i, item);
            env->DeleteLocalRef(item);
        }
        env->DeleteLocalRef(stringClass);
        return result;
    });
}

JNIEXPORT jlong JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_droppedEvents(JNIEnv* env, jclass,
                                                              jstring sessionId) {
    return guarded(env, [&]() -> jlong {
        const JniChars id(env, sessionId);

        std::shared_ptr<EventQueue> queue;
        {
            std::lock_guard<std::mutex> lock(registry().mutex);
            const auto it = registry().queues.find(id.str());
            if (it != registry().queues.end()) {
                queue = it->second;
            }
        }

        return static_cast<jlong>(queue ? queue->items.dropped() : 0);
    });
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_nativeInit(JNIEnv* env, jclass clazz) {
    guarded(env, [&]() -> void {
        if (g_protectClass) {
            return;
        }
        g_protectClass = static_cast<jclass>(env->NewGlobalRef(clazz));
        g_protectMethod = env->GetStaticMethodID(g_protectClass, "protectSocket", "(I)Z");
        g_protectReadyMethod = env->GetStaticMethodID(g_protectClass, "socketProtectorReady", "()Z");
        g_tunnelMethod = env->GetStaticMethodID(g_protectClass, "createTunnelInterface",
                                                "(Ljava/lang/String;)I");
    });
}

} // extern "C"

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    jni::g_vm = vm;
    return JNI_VERSION_1_6;
}
