cmake_minimum_required(VERSION 3.22)

project(zae
    VERSION 0.1.0
    DESCRIPTION "ZAE native layer: OpenVPN 3 Core, privileged helper, JNI bindings"
    LANGUAGES C CXX
)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Часть зависимостей (jsoncpp 1.8.4) объявляет cmake_minimum_required ниже 3.5,
# а такая поддержка удалена из CMake 4. Понижаем минимальный порог политик.
set(CMAKE_POLICY_VERSION_MINIMUM 3.5 CACHE STRING "Минимальная версия политик CMake")

set(CMAKE_POSITION_INDEPENDENT_CODE ON)

option(USE_MBEDTLS "Use mbedTLS as the crypto backend" ON)
option(USE_OPENSSL "Use OpenSSL as the crypto backend" OFF)
option(OPENVPN3_BUILD_TESTS "Build OpenVPN 3 Core tests" OFF)
option(OPENVPN3_BUILD_SAMPLES "Build OpenVPN 3 Core samples" OFF)

if(USE_MBEDTLS AND USE_OPENSSL)
    message(FATAL_ERROR "Use only one crypto backend: USE_MBEDTLS or USE_OPENSSL")
endif()

if(NOT USE_MBEDTLS AND NOT USE_OPENSSL)
    message(FATAL_ERROR "Enable exactly one crypto backend: USE_MBEDTLS or USE_OPENSSL")
endif()

list(APPEND CMAKE_MODULE_PATH "${CMAKE_CURRENT_SOURCE_DIR}/cmake")

# enable_testing() должен вызываться в корневом CMakeLists.txt: иначе
# ctest не находит зарегистрированные тесты в подкаталогах.
enable_testing()

include(cmake/dependencies.cmake)

# Общий слой жизненного цикла сессии: используется и JNI-обвязкой, и helper-ом.
add_subdirectory(core)

# Защищённый IPC-протокол версии 1: серверная и клиентская части.
add_subdirectory(ipc)

# Привилегированный помощник macOS (LaunchDaemon).
#
# Помощник работает только на macOS: он создаёт utun-интерфейсы и управляет
# настройками сети через SystemConfiguration.
if(APPLE)
    add_subdirectory(helper)
endif()

# Стресс-тест жизненного цикла сессии: контроль дескрипторов и памяти.
add_subdirectory(stress)

# Бенчмарк крипто-бэкендов (mbedTLS и OpenSSL).
add_subdirectory(bench)

# JNI-обвязка для Android. Собирается только под Android.
if(ANDROID)
    add_subdirectory(jni)
endif()
