// JNI-обвязка ZAE для Android.
//
// В M0 — заглушка с проверкой, что JNI-слой линкуется и загружается.
// Полноценная реализация (потоки, владение ресурсами, protect/detachFd) — M1/M2.

#include <jni.h>

#include <string>

#include "zae/core/session_manager.hpp"

extern "C" {

JNIEXPORT jstring JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF("0.1.0");
}

JNIEXPORT jstring JNICALL
Java_io_github_yokitoki_zae_tv_native_ZaeNative_createSession(JNIEnv* env, jclass,
                                                               jstring profileId,
                                                               jstring config) {
    const char* profile = env->GetStringUTFChars(profileId, nullptr);
    const char* configuration = env->GetStringUTFChars(config, nullptr);

    zae::core::SessionManager manager;
    const auto id = manager.createSession(profile, configuration, nullptr);

    env->ReleaseStringUTFChars(profileId, profile);
    env->ReleaseStringUTFChars(config, configuration);

    return env->NewStringUTF(id.c_str());
}

} // extern "C"
