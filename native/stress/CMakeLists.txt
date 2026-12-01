# Стресс-тест нативного слоя ZAE.
#
# Каталог собирается двумя способами:
#
#  1. Как подкаталог корневого проекта native — для этого в
#     native/CMakeLists.txt должна быть строка `add_subdirectory(stress)`.
#     В этом режиме используются цели родительского проекта.
#
#  2. Как самостоятельный проект — чтобы стресс-тест можно было собрать и
#     запустить, не трогая чужие файлы:
#
#         cmake -S native/stress -B /tmp/zae-stress-build
#         cmake --build /tmp/zae-stress-build
#         ctest --test-dir /tmp/zae-stress-build --output-on-failure
#
#     В этом режиме подключается корневой проект native целиком.

cmake_minimum_required(VERSION 3.22)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
    # --- Автономный режим ----------------------------------------------------
    project(zae_stress LANGUAGES C CXX)

    set(CMAKE_CXX_STANDARD 20)
    set(CMAKE_CXX_STANDARD_REQUIRED ON)
    set(CMAKE_CXX_EXTENSIONS OFF)

    # Часть зависимостей (jsoncpp 1.8.4) объявляет cmake_minimum_required
    # ниже 3.5, а такая поддержка удалена из CMake 4.
    set(CMAKE_POLICY_VERSION_MINIMUM 3.5 CACHE STRING "Минимальная версия политик CMake")

    if(NOT CMAKE_BUILD_TYPE)
        set(CMAKE_BUILD_TYPE "Release" CACHE STRING "Тип сборки" FORCE)
    endif()

    if(APPLE)
        # Те же параметры, что задаёт native/cmake/toolchains/macos.cmake:
        # без них автономная сборка выбрала бы системную архитектуру и
        # целевую версию macOS по умолчанию.
        if(NOT CMAKE_OSX_ARCHITECTURES)
            set(CMAKE_OSX_ARCHITECTURES "arm64" CACHE STRING "Целевые архитектуры macOS")
        endif()
        if(NOT CMAKE_OSX_DEPLOYMENT_TARGET)
            set(CMAKE_OSX_DEPLOYMENT_TARGET "13.0" CACHE STRING "Минимальная версия macOS")
        endif()
    endif()

    # enable_testing() должен вызываться в корневом CMakeLists.txt.
    enable_testing()

    # Переиспользование уже скачанных зависимостей.
    #
    # Автономная сборка каталога stress поднимает корневой проект native,
    # а тот скачивает asio, lz4, jsoncpp, xxHash и mbedTLS через
    # FetchContent. Если основная сборка уже выполнялась, её копии
    # зависимостей лежат в native/build/<пресет>/_deps — переиспользуем их,
    # чтобы автономная сборка не требовала повторной загрузки.
    set(ZAE_STRESS_REUSE_DEPS_DIR
        "${CMAKE_CURRENT_SOURCE_DIR}/../build/macos-arm64/_deps"
        CACHE PATH "Каталог с уже скачанными зависимостями нативного слоя")

    foreach(dependency asio lz4 jsoncpp xxhash mbedtls)
        string(TOUPPER "${dependency}" dependency_upper)
        set(source_dir "${ZAE_STRESS_REUSE_DEPS_DIR}/${dependency}-src")
        if(EXISTS "${source_dir}" AND NOT DEFINED FETCHCONTENT_SOURCE_DIR_${dependency_upper})
            set(FETCHCONTENT_SOURCE_DIR_${dependency_upper} "${source_dir}" CACHE PATH
                "Источник зависимости ${dependency} (переиспользуется, загрузка не нужна)")
            message(STATUS "Переиспользуется зависимость ${dependency}: ${source_dir}")
        endif()
    endforeach()

    # Корневой проект native подключается как подкаталог: он создаёт
    # zae_core, zae_openvpn3_static и остальные цели, нужные тесту.
    add_subdirectory("${CMAKE_CURRENT_SOURCE_DIR}/.." "${CMAKE_CURRENT_BINARY_DIR}/native")
endif()

if(NOT TARGET zae_core)
    message(FATAL_ERROR
        "Стресс-тест требует цели zae_core. Добавьте в native/CMakeLists.txt строку "
        "`add_subdirectory(stress)` или соберите каталог автономно: "
        "cmake -S native/stress -B <каталог сборки>")
endif()

add_executable(zae_stress_test
    stress_test.cpp
    resource_probe.cpp
)

target_compile_features(zae_stress_test PRIVATE cxx_std_20)

target_link_libraries(zae_stress_test PRIVATE
    zae_core
    zae_openvpn3_static
    zae_mac_dns
)

if(APPLE)
    # libproc содержит proc_pidinfo(), которым считаются открытые
    # файловые дескрипторы.
    target_link_libraries(zae_stress_test PRIVATE proc)
endif()

# Тест не требует root и не требует сети: при недоступном тестовом сервере
# сетевая часть пропускается, а циклы идут против локального закрытого порта.
add_test(NAME native_stress COMMAND zae_stress_test)
set_tests_properties(native_stress PROPERTIES TIMEOUT 1800)
