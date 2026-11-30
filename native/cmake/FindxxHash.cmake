# Find-модуль для xxHash.
#
# Ядро OpenVPN 3 Core вызывает find_package(xxHash REQUIRED) и ожидает таргет
# xxHash::xxhash. xxHash собирается из исходников через FetchContent
# (native/cmake/dependencies.cmake).
#
# Важно: каталог с xxhash.h должен указывать на зафиксированную версию 0.8.0.
# lz4 1.8.3 содержит собственную копию xxhash 0.6.2, и если её каталог
# окажется раньше в списке include-путей, ядро соберётся с устаревшей версией.

include(FindPackageHandleStandardArgs)

if(TARGET xxHash::xxhash)
    find_package_handle_standard_args(xxHash DEFAULT_MSG)
    return()
endif()

find_path(XXHASH_INCLUDE_DIR NAMES xxhash.h)

find_package_handle_standard_args(xxHash DEFAULT_MSG XXHASH_INCLUDE_DIR)

if(xxHash_FOUND AND NOT TARGET xxHash::xxhash)
    add_library(xxHash::xxhash INTERFACE IMPORTED)
    set_target_properties(xxHash::xxhash PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${XXHASH_INCLUDE_DIR}")
endif()

mark_as_advanced(XXHASH_INCLUDE_DIR)
