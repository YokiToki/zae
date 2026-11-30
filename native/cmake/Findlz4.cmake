# Find-модуль для lz4.
#
# Ядро OpenVPN 3 Core вызывает find_package(lz4 REQUIRED) и ожидает таргет
# lz4::lz4. Настоящий lz4 собирается из исходников через FetchContent,
# поэтому модуль предпочитает уже подготовленный таргет.

include(FindPackageHandleStandardArgs)

if(TARGET lz4::lz4)
    find_package_handle_standard_args(lz4 DEFAULT_MSG)
    return()
endif()

find_path(LZ4_INCLUDE_DIR NAMES lz4.h)
find_library(LZ4_LIBRARY NAMES lz4)

find_package_handle_standard_args(lz4 DEFAULT_MSG LZ4_LIBRARY LZ4_INCLUDE_DIR)

if(lz4_FOUND AND NOT TARGET lz4::lz4)
    add_library(lz4::lz4 UNKNOWN IMPORTED)
    set_target_properties(lz4::lz4 PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${LZ4_INCLUDE_DIR}"
        IMPORTED_LOCATION "${LZ4_LIBRARY}")
endif()

mark_as_advanced(LZ4_INCLUDE_DIR LZ4_LIBRARY)
