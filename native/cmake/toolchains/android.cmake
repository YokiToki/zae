# Toolchain-файл для Android (NDK r28).
#
# Требуется NDK r28: начиная с Android 15 поддерживаются устройства
# с 16 КБ страницей памяти, и r28 собирает библиотеки с нужным выравниванием.

set(CMAKE_SYSTEM_NAME Android)
set(CMAKE_SYSTEM_VERSION 28)

# ANDROID_NDK должен быть задан в окружении или через -D.
#
# CMake не переносит переменные окружения в обычные переменные, поэтому
# читаем оба варианта явно: ANDROID_NDK, ANDROID_NDK_ROOT или ANDROID_NDK_HOME.
if(NOT ANDROID_NDK)
    if(DEFINED ENV{ANDROID_NDK})
        set(ANDROID_NDK "$ENV{ANDROID_NDK}")
    elseif(DEFINED ENV{ANDROID_NDK_ROOT})
        set(ANDROID_NDK "$ENV{ANDROID_NDK_ROOT}")
    elseif(DEFINED ENV{ANDROID_NDK_HOME})
        set(ANDROID_NDK "$ENV{ANDROID_NDK_HOME}")
    endif()
endif()

if(NOT ANDROID_NDK)
    message(FATAL_ERROR
        "ANDROID_NDK is not set. Pass -DANDROID_NDK=<path> or set the "
        "ANDROID_NDK environment variable.")
endif()

set(ANDROID_NDK "${ANDROID_NDK}" CACHE PATH "Путь к Android NDK" FORCE)

# Используем официальные toolchain-файлы NDK.
include("${ANDROID_NDK}/build/cmake/android.toolchain.cmake")

set(ANDROID_STL "c++_shared" CACHE STRING "Реализация C++ STL")
set(ANDROID_PLATFORM "android-28" CACHE STRING "Минимальный уровень API")
set(ANDROID_ARM_NEON TRUE CACHE BOOL "Включить NEON")

# 16 КБ страница памяти: выравнивание секций.
set(CMAKE_ANDROID_SUPPORT_ALIGNED_16KB_PAGES TRUE CACHE BOOL "Выравнивание под 16 КБ страницу памяти")

# Тип сборки по умолчанию — Release. Без него в libzae.so попадает
# отладочная информация (~17 МБ из 21 МБ).
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE "Release" CACHE STRING "Тип сборки" FORCE)
endif()
