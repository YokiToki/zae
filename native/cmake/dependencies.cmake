# Подключение нативных зависимостей ядра OpenVPN 3 Core.
#
# Ядро использует find_package() для asio, lz4, jsoncpp и xxHash, а также
# требует крипто-библиотеку. Готовых пакетов нет, поэтому зависимости
# собираются из исходников через FetchContent с зафиксированными URL и SHA256,
# а собственные Find-модули экспортируют импортированные таргеты с
# ожидаемыми ядром именами.
#
# Важно: ядру нужна ПРОПАТЧЕННАЯ asio (патчи лежат в подмодуле
# native/openvpn3/deps/asio/patches) — без них сборка не проходит.
#
# Тесты и примеры зависимостей отключаются: они не нужны для сборки ядра,
# а в некоторых версиях (mbedTLS 2.28.4) не собираются современными
# компиляторами.

include(FetchContent)

include(${CMAKE_CURRENT_LIST_DIR}/../deps/versions.cmake)

# DOWNLOAD_EXTRACT_TIMESTAMP появился в CMake 3.24. На более старых версиях
# (в частности, на 3.22.1 из Android SDK, которую использует AGP) эта опция
# не распознаётся и «съедает» значение URL_HASH, из-за чего загрузка
# зависимостей падает. Поэтому опцию передаём только начиная с CMake 3.24.
if(CMAKE_VERSION VERSION_GREATER_EQUAL 3.24)
    set(ZAE_DOWNLOAD_EXTRACT_TIMESTAMP DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
else()
    set(ZAE_DOWNLOAD_EXTRACT_TIMESTAMP)
endif()

set(OPENVPN3_SOURCE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/openvpn3"
    CACHE PATH "Каталог подмодуля OpenVPN 3 Core")

# Все зависимости собираются статически.
#
# По умолчанию CMake строит разделяемые библиотеки (BUILD_SHARED_LIBS=ON).
# Для zae это недопустимо: во-первых, в APK попадали лишние .so (jsoncpp),
# во-вторых, mbedTLS 3.x собирает вспомогательные libeverest.dylib и
# libp256m.dylib, а на macOS помощник устанавливается в
# /Library/PrivilegedHelperTools, где рядом нет сторонних dylib.
#
# Значение выставляется до всех вызовов FetchContent, иначе зависимости,
# подключённые раньше, успевают собраться как разделяемые.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "Собирать статические библиотеки" FORCE)

if(NOT EXISTS "${OPENVPN3_SOURCE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR
        "Подмодуль OpenVPN 3 Core не найден в ${OPENVPN3_SOURCE_DIR}. "
        "Выполните: git submodule update --init --recursive")
endif()

# Патчи ZAE к исходникам ядра применяются к рабочему дереву подмодуля.
# Список патчей лежит в native/patches/openvpn3. Сами патчи хранятся в
# репозитории ZAE, а не в подмодуле: указатель подмодуля остаётся на
# upstream-коммите, и изменения рабочего дерева подмодуля не коммитятся.
#
# Сейчас есть один патч: 0001-disable-upstream-mac-dns.patch отключает
# штатный механизм управления DNS ядра на macOS. Он работает в общем с
# другими клиентами OpenVPN пространстве имён и при завершении туннеля
# стирает системный DNS целиком — в том числе DNS, настроенный посторонним
# клиентом. Механизм применения остаётся: патч, добавленный в каталог,
# будет применён при следующей сборке.
execute_process(
    COMMAND ${CMAKE_COMMAND}
        -DOPENVPN3_SOURCE_DIR=${OPENVPN3_SOURCE_DIR}
        -DOPENVPN3_PATCH_DIR=${CMAKE_CURRENT_LIST_DIR}/../patches/openvpn3
        -P ${CMAKE_CURRENT_LIST_DIR}/apply_openvpn3_patches.cmake
    RESULT_VARIABLE patch_result
    OUTPUT_VARIABLE patch_output
    ERROR_VARIABLE patch_output
)
if(NOT patch_result EQUAL 0)
    message(FATAL_ERROR "Не удалось применить патчи ядра OpenVPN 3:\n${patch_output}")
endif()
message(STATUS "${patch_output}")

# --- asio (только заголовки, требуется пропатченная версия) -----------------

set(ASIO_PATCH_DIR "${OPENVPN3_SOURCE_DIR}/deps/asio/patches")

FetchContent_Declare(asio
    URL           "${ASIO_URL}"
    URL_HASH      SHA256=${ASIO_SHA256}
    PATCH_COMMAND ${CMAKE_COMMAND}
                  -DASIO_SOURCE_DIR=<SOURCE_DIR>
                  -DASIO_PATCH_DIR=${ASIO_PATCH_DIR}
                  -P ${CMAKE_CURRENT_LIST_DIR}/apply_asio_patches.cmake
    ${ZAE_DOWNLOAD_EXTRACT_TIMESTAMP}
    SOURCE_SUBDIR asio-has-no-cmake-project
)

# asio — библиотека только из заголовков, CMake-проекта у неё нет.
# SOURCE_SUBDIR выше указывает на несуществующий каталог, чтобы CMake
# не пытался добавить его через add_subdirectory.
FetchContent_MakeAvailable(asio)

if(NOT TARGET asio::asio)
    add_library(asio::asio INTERFACE IMPORTED)
    set_target_properties(asio::asio PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${asio_SOURCE_DIR}/asio/include")
endif()

# Каталог заголовков asio нужен и модулю Findasio.cmake.
set(ASIO_INCLUDE_DIR "${asio_SOURCE_DIR}/asio/include" CACHE PATH "Каталог заголовков asio")

# --- lz4 -------------------------------------------------------------------
#
# lz4 1.8.3 (версия, закреплённая upstream) не содержит корневого
# CMakeLists.txt, поэтому библиотека собирается напрямую из исходника
# lib/lz4.c — так же, как это делает upstream (deps/lz4/build-lz4).

FetchContent_Declare(lz4
    URL           "${LZ4_URL}"
    URL_HASH      SHA256=${LZ4_SHA256}
    ${ZAE_DOWNLOAD_EXTRACT_TIMESTAMP}
    SOURCE_SUBDIR lz4-has-no-cmake-project
)
FetchContent_GetProperties(lz4)
if(NOT lz4_POPULATED)
    FetchContent_Populate(lz4)
endif()

add_library(lz4_static STATIC "${lz4_SOURCE_DIR}/lib/lz4.c")

target_include_directories(lz4_static PUBLIC "${lz4_SOURCE_DIR}/lib")
target_compile_features(lz4_static PRIVATE cxx_std_11)
set_target_properties(lz4_static PROPERTIES
    POSITION_INDEPENDENT_CODE ON
    C_STANDARD 99
)

if(NOT TARGET lz4::lz4)
    add_library(lz4::lz4 INTERFACE IMPORTED)
    set_target_properties(lz4::lz4 PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${lz4_SOURCE_DIR}/lib"
        INTERFACE_LINK_LIBRARIES lz4_static)
endif()

# --- jsoncpp ---------------------------------------------------------------

set(JSONCPP_WITH_TESTS OFF CACHE BOOL "" FORCE)
set(JSONCPP_WITH_POST_BUILD_UNITTEST OFF CACHE BOOL "" FORCE)
set(JSONCPP_WITH_CMAKE_PACKAGE ON CACHE BOOL "" FORCE)
set(JSONCPP_WITH_EXAMPLE OFF CACHE BOOL "" FORCE)
set(JSONCPP_WITH_WARNING_AS_ERROR OFF CACHE BOOL "" FORCE)

FetchContent_Declare(jsoncpp
    URL           "${JSONCPP_URL}"
    URL_HASH      SHA256=${JSONCPP_SHA256}
    ${ZAE_DOWNLOAD_EXTRACT_TIMESTAMP}
)
FetchContent_MakeAvailable(jsoncpp)

if(NOT TARGET JsonCpp::JsonCpp)
    add_library(JsonCpp::JsonCpp INTERFACE IMPORTED)
    set_target_properties(JsonCpp::JsonCpp PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${jsoncpp_SOURCE_DIR}/include"
        INTERFACE_LINK_LIBRARIES jsoncpp_static)
endif()

# --- xxHash ----------------------------------------------------------------
#
# xxHash 0.8.0 (версия, закреплённая upstream) не содержит корневого
# CMakeLists.txt, поэтому библиотека собирается напрямую из исходника
# xxhash.c — так же, как это делает upstream.

FetchContent_Declare(xxhash
    URL           "${XXHASH_URL}"
    URL_HASH      SHA256=${XXHASH_SHA256}
    ${ZAE_DOWNLOAD_EXTRACT_TIMESTAMP}
    SOURCE_SUBDIR xxhash-has-no-cmake-project
)
FetchContent_GetProperties(xxhash)
if(NOT xxhash_POPULATED)
    FetchContent_Populate(xxhash)
endif()

add_library(xxhash_static STATIC "${xxhash_SOURCE_DIR}/xxhash.c")

target_include_directories(xxhash_static PUBLIC "${xxhash_SOURCE_DIR}")
set_target_properties(xxhash_static PROPERTIES
    POSITION_INDEPENDENT_CODE ON
    C_STANDARD 99
)

if(NOT TARGET xxHash::xxhash)
    add_library(xxHash::xxhash INTERFACE IMPORTED)
    set_target_properties(xxHash::xxhash PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${xxhash_SOURCE_DIR}"
        INTERFACE_LINK_LIBRARIES xxhash_static)
endif()

# Каталог заголовков xxHash нужен и модулю FindxxHash.cmake.
set(XXHASH_INCLUDE_DIR "${xxhash_SOURCE_DIR}" CACHE PATH "Каталог заголовков xxHash")

# --- Крипто-бэкенд ---------------------------------------------------------

if(USE_MBEDTLS)
    set(ENABLE_TESTING OFF CACHE BOOL "" FORCE)
    set(ENABLE_PROGRAMS OFF CACHE BOOL "" FORCE)
    set(ENABLE_SHARED OFF CACHE BOOL "" FORCE)
    set(USE_STATIC_MBEDTLS_LIBRARY ON CACHE BOOL "" FORCE)
    set(USE_SHARED_MBEDTLS_LIBRARY OFF CACHE BOOL "" FORCE)

    # mbedTLS собирается отдельным CMake-проектом, и без явного типа сборки
    # он наследует пустой CMAKE_BUILD_TYPE, то есть компилируется без
    # оптимизаций. На Apple Silicon это даёт просадку скорости AEAD примерно
    # в 10 раз (замер: native/bench/crypto_bench.cpp), поэтому тип сборки
    # задаётся явно.
    set(CMAKE_BUILD_TYPE "Release" CACHE STRING "Тип сборки зависимостей" FORCE)

    # Пользовательская конфигурация mbedTLS: разрешает проверку сертификата
    # сервера без имени хоста (mbedTLS 3.6+). Идентификацию сервера OpenVPN
    # выполняет самостоятельно, поэтому поведение совпадает с upstream-фиксом
    # ee481a02, но без изменения подмодуля.
    set(MBEDTLS_USER_CONFIG_FILE "${CMAKE_CURRENT_LIST_DIR}/mbedtls_user_config.h"
        CACHE FILEPATH "Пользовательская конфигурация mbedTLS" FORCE)

    FetchContent_Declare(mbedtls
        URL           "${MBEDTLS_URL}"
        URL_HASH      SHA256=${MBEDTLS_SHA256}
        ${ZAE_DOWNLOAD_EXTRACT_TIMESTAMP}
    )
    FetchContent_MakeAvailable(mbedtls)

    if(NOT TARGET mbedTLS::mbedTLS)
        add_library(mbedTLS::mbedTLS INTERFACE IMPORTED)
        set_target_properties(mbedTLS::mbedTLS PROPERTIES
            INTERFACE_INCLUDE_DIRECTORIES "${mbedtls_SOURCE_DIR}/include"
            INTERFACE_LINK_LIBRARIES mbedtls mbedx509 mbedcrypto)
    endif()
    message(STATUS "Крипто-бэкенд: mbedTLS ${MBEDTLS_VERSION}")
elseif(USE_OPENSSL)
    find_package(OpenSSL REQUIRED)
    message(STATUS "Крипто-бэкенд: OpenSSL ${OPENSSL_VERSION}")
endif()
