# Toolchain-файл для macOS (Apple Silicon).
#
# Основной сценарий — сборка на Apple Silicon. Универсальные бинарники
# (x86_64 + arm64) собираются отдельно через CMAKE_OSX_ARCHITECTURES.

set(CMAKE_OSX_DEPLOYMENT_TARGET "13.0" CACHE STRING "Минимальная версия macOS")

if(NOT CMAKE_OSX_ARCHITECTURES)
    set(CMAKE_OSX_ARCHITECTURES "arm64" CACHE STRING "Целевые архитектуры macOS")
endif()

set(CMAKE_OSX_SYSROOT "macosx" CACHE STRING "Sysroot macOS")

set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Тип сборки по умолчанию — Release. Без него CMake не добавляет флаги
# оптимизации, а собранная библиотека содержит отладочную информацию
# (для libzae.so это ~17 МБ из 21 МБ).
if(NOT CMAKE_BUILD_TYPE)
    set(CMAKE_BUILD_TYPE "Release" CACHE STRING "Тип сборки" FORCE)
endif()
