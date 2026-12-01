# JNI-обвязка для Android.
#
# Собирается в разделяемую библиотеку libzae.so, которая входит в APK.

add_library(zae SHARED
    zae_jni.cpp
)

target_include_directories(zae PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../core/include"
)

# zae_core использует API клиента ядра OpenVPN 3 (openvpn::ClientAPI::OpenVPNClient),
# реализация которого находится в zae_openvpn3_static — без неё линковка
# libzae.so падает с неопределёнными символами.
target_link_libraries(zae PRIVATE zae_core zae_openvpn3_static zae_mac_dns)

target_compile_features(zae PRIVATE cxx_std_20)

# Журнал Android (__android_log_print) — часть платформенной библиотеки.
find_library(ZAE_ANDROID_LOG log)
if(NOT ZAE_ANDROID_LOG)
    message(FATAL_ERROR "Не найдена библиотека Android log")
endif()
target_link_libraries(zae PRIVATE ${ZAE_ANDROID_LOG})

# Выравнивание LOAD-сегментов под 16 КБ страницу памяти (Android 15+).
#
# NDK включает -Wl,-z,max-page-size=16384 только для 64-битных ABI,
# поэтому для armeabi-v7a флаг задаётся явно.
if(ANDROID)
    target_link_options(zae PRIVATE "-Wl,-z,max-page-size=16384")
endif()

set_target_properties(zae PROPERTIES
    OUTPUT_NAME "zae"
)
