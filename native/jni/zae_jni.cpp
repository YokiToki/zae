// JNI-обвязка ZAE для Android.
//
// Слой отдаёт Kotlin-стороне три вещи:
//   * управление сессиями (создать, остановить, ответить на запрос
//     учётных данных);
//   * очередь событий, которую Kotlin опрашивает фоновым корутином;
//   * обратный вызов protect(fd) — ядро просит исключить транспортный
//     сокет из маршрутизации через сам VPN.
//
// Обратные вызовы выполняются из потока ядра, который не привязан к JVM,
// поэтому перед вызовом Java поток присоединяется к JVM через
// AttachCurrentThread и отсоединяется после вызова.

#include <jni.h>

#include <android/log.h>

#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include <unistd.h>

#include "zae/core/session_manager.hpp"

namespace jni {
/// Ссылка на JVM, сохранённая в JNI_OnLoad.
JavaVM* g_vm = nullptr;
} // namespace jni

namespace {

constexpr char kLogTag[] = "zae-jni";

/// Очередь событий сессии, опрашиваемая из Kotlin.
struct EventQueue {
    std::mutex mutex;
    std::deque<std::string> items;
};

/// Реестр сессий и их очередей событий.
struct Registry {
    std::mutex mutex;
    zae::core::SessionManager manager;
    std::map<std::string, std::shared_ptr<EventQueue>> queues;
};

Registry& registry() {
    static Registry instance;
    return instance;
}

/// Глобальная ссылка на класс Kotlin, из которого вызывается protect(fd).
jclass g_protectClass = nullptr;
jmethodID g_protectMethod = nullptr;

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

/// Тун-интерфейс Android: дескриптор из ParcelFileDescriptor.detachFd().
///
/// Владение дескриптором остаётся здесь: ядро оборачивает его в
/// asio::posix::stream_descriptor без права закрытия, поэтому закрывает
/// провайдер — ровно один раз.
class FdTunProvider final : public zae::core::TunProvider {
  public:
    explicit FdTunProvider(int fd)
        : fd_(fd) {}

    ~FdTunProvider() override { teardown(); }

    int establish() override {
        if (fd_ < 0) {
            return -1;
        }
        return fd_;
    }

    void teardown() noexcept override {
        if (fd_ >= 0) {
            ::close(fd_);
            fd_ = -1;
        }
    }

  private:
    int fd_;
};

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF("0.1.0");
}

JNIEXPORT jstring JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_createSession(JNIEnv* env, jclass,
                                                               jstring profileId,
                                                               jstring config,
                                                               jint tunFd) {
    const char* profile = env->GetStringUTFChars(profileId, nullptr);
    const char* configuration = env->GetStringUTFChars(config, nullptr);

    auto queue = std::make_shared<EventQueue>();
    zae::core::SessionOptions options;
    // На Android транспортный сокет обязан быть исключён из маршрутизации
    // через сам VPN, иначе соединение с сервером не установится.
    options.requireSocketProtect = true;

    if (tunFd >= 0) {
        options.tun = std::make_shared<FdTunProvider>(static_cast<int>(tunFd));
    }

    // Защита транспортных сокетов: ядро вызывает обратный вызов из своего
    // потока, поэтому здесь обращаемся к Kotlin через JNI.
    options.protect = [](int fd, const std::string& remote, bool ipv6) -> bool {
        (void)remote;
        (void)ipv6;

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
    };

    std::string id;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        id = registry().manager.createSession(
            profile, configuration,
            [queue](const zae::core::SessionEvent& event) {
                std::lock_guard<std::mutex> lock(queue->mutex);
                queue->items.push_back(encodeEvent(event));
            },
            std::move(options));
        registry().queues.emplace(id, queue);
    }

    env->ReleaseStringUTFChars(profileId, profile);
    env->ReleaseStringUTFChars(config, configuration);

    return env->NewStringUTF(id.c_str());
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_stopSession(JNIEnv* env, jclass,
                                                             jstring sessionId) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        registry().manager.stopSession(id);
        registry().queues.erase(id);
    }
    env->ReleaseStringUTFChars(sessionId, id);
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_provideCredentials(JNIEnv* env, jclass,
                                                                   jstring sessionId,
                                                                   jstring username,
                                                                   jstring password) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);
    const char* user = env->GetStringUTFChars(username, nullptr);
    const char* secret = env->GetStringUTFChars(password, nullptr);

    std::shared_ptr<zae::core::Session> session;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        session = registry().manager.session(id);
    }

    if (session) {
        session->provideCredentials(user, secret);
    }

    env->ReleaseStringUTFChars(sessionId, id);
    env->ReleaseStringUTFChars(username, user);
    env->ReleaseStringUTFChars(password, secret);
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_provideChallengeResponse(JNIEnv* env, jclass,
                                                                         jstring sessionId,
                                                                         jstring response) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);
    const char* answer = env->GetStringUTFChars(response, nullptr);

    std::shared_ptr<zae::core::Session> session;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        session = registry().manager.session(id);
    }

    if (session) {
        session->provideChallengeResponse(answer);
    }

    env->ReleaseStringUTFChars(sessionId, id);
    env->ReleaseStringUTFChars(response, answer);
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_cancelAuth(JNIEnv* env, jclass,
                                                           jstring sessionId) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);

    std::shared_ptr<zae::core::Session> session;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        session = registry().manager.session(id);
    }

    if (session) {
        session->cancelAuth();
    }

    env->ReleaseStringUTFChars(sessionId, id);
}

JNIEXPORT jint JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_sessionState(JNIEnv* env, jclass,
                                                              jstring sessionId) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);

    std::shared_ptr<zae::core::Session> session;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        session = registry().manager.session(id);
    }

    const auto state = session ? session->state() : zae::core::SessionState::Disconnected;

    env->ReleaseStringUTFChars(sessionId, id);
    return static_cast<jint>(state);
}

JNIEXPORT jlongArray JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_sessionStats(JNIEnv* env, jclass,
                                                             jstring sessionId) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);

    std::shared_ptr<zae::core::Session> session;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        session = registry().manager.session(id);
    }

    const auto stats = session ? session->stats() : zae::core::TrafficStats{};

    env->ReleaseStringUTFChars(sessionId, id);

    const jlong values[2] = {static_cast<jlong>(stats.bytesIn),
                             static_cast<jlong>(stats.bytesOut)};
    jlongArray result = env->NewLongArray(2);
    env->SetLongArrayRegion(result, 0, 2, values);
    return result;
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_pollEvents(JNIEnv* env, jclass,
                                                            jstring sessionId) {
    const char* id = env->GetStringUTFChars(sessionId, nullptr);

    std::shared_ptr<EventQueue> queue;
    {
        std::lock_guard<std::mutex> lock(registry().mutex);
        const auto it = registry().queues.find(id);
        if (it != registry().queues.end()) {
            queue = it->second;
        }
    }

    std::vector<std::string> events;
    if (queue) {
        std::lock_guard<std::mutex> lock(queue->mutex);
        events.assign(queue->items.begin(), queue->items.end());
        queue->items.clear();
    }

    env->ReleaseStringUTFChars(sessionId, id);

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(events.size()), stringClass,
                                              nullptr);
    for (jsize i = 0; i < static_cast<jsize>(events.size()); ++i) {
        jstring item = env->NewStringUTF(events[static_cast<size_t>(i)].c_str());
        env->SetObjectArrayElement(result, i, item);
        env->DeleteLocalRef(item);
    }
    env->DeleteLocalRef(stringClass);
    return result;
}

JNIEXPORT void JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_nativeInit(JNIEnv* env, jclass clazz) {
    if (g_protectClass) {
        return;
    }
    g_protectClass = static_cast<jclass>(env->NewGlobalRef(clazz));
    g_protectMethod = env->GetStaticMethodID(g_protectClass, "protectSocket", "(I)Z");
}

} // extern "C"

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    jni::g_vm = vm;
    return JNI_VERSION_1_6;
}
