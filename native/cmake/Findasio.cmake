# Find-модуль для asio.
#
# Ядро OpenVPN 3 Core вызывает find_package(asio REQUIRED) и ожидает
# импортированный таргет asio::asio. Настоящий asio собирается из исходников
# через FetchContent (native/cmake/dependencies.cmake) с наложенными патчами
# upstream, поэтому этот модуль использует уже подготовленные таргет и
# переменные, а не ищет системную установку.

include(FindPackageHandleStandardArgs)

if(TARGET asio::asio)
    find_package_handle_standard_args(asio DEFAULT_MSG)
    return()
endif()

# asio — библиотека только из заголовков: ищем каталог с asio.hpp.
find_path(ASIO_INCLUDE_DIR NAMES asio.hpp)

find_package_handle_standard_args(asio DEFAULT_MSG ASIO_INCLUDE_DIR)

if(asio_FOUND AND NOT TARGET asio::asio)
    add_library(asio::asio INTERFACE IMPORTED)
    set_target_properties(asio::asio PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${ASIO_INCLUDE_DIR}")
endif()

mark_as_advanced(ASIO_INCLUDE_DIR)
