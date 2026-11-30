# Find-модуль для mbedTLS.
#
# Ядро OpenVPN 3 Core вызывает find_package(mbedTLS REQUIRED) и ожидает таргет
# mbedTLS::mbedTLS. mbedTLS собирается из исходников через FetchContent
# (native/cmake/dependencies.cmake), поэтому модуль предпочитает уже
# подготовленный таргет, а системную установку использует только как запасной
# вариант.

include(FindPackageHandleStandardArgs)

if(TARGET mbedTLS::mbedTLS)
    find_package_handle_standard_args(mbedTLS DEFAULT_MSG)
    return()
endif()

find_path(MBEDTLS_INCLUDE_DIR NAMES mbedtls/version.h)
find_library(MBEDTLS_LIBRARY NAMES mbedtls libmbedtls)
find_library(MBEDX509_LIBRARY NAMES mbedx509 libmbedx509)
find_library(MBEDCRYPTO_LIBRARY NAMES mbedcrypto libmbedcrypto)

find_package_handle_standard_args(mbedTLS
    REQUIRED_VARS MBEDTLS_LIBRARY MBEDTLS_INCLUDE_DIR
    HANDLE_COMPONENTS
)

if(mbedTLS_FOUND AND NOT TARGET mbedTLS::mbedTLS)
    add_library(mbedTLS::mbedTLS UNKNOWN IMPORTED)
    set_target_properties(mbedTLS::mbedTLS PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${MBEDTLS_INCLUDE_DIR}"
        IMPORTED_LOCATION "${MBEDTLS_LIBRARY}")

    if(MBEDX509_LIBRARY)
        set_property(TARGET mbedTLS::mbedTLS APPEND PROPERTY
            INTERFACE_LINK_LIBRARIES "${MBEDX509_LIBRARY}")
    endif()
    if(MBEDCRYPTO_LIBRARY)
        set_property(TARGET mbedTLS::mbedTLS APPEND PROPERTY
            INTERFACE_LINK_LIBRARIES "${MBEDCRYPTO_LIBRARY}")
    endif()
endif()

mark_as_advanced(MBEDTLS_INCLUDE_DIR MBEDTLS_LIBRARY MBEDX509_LIBRARY MBEDCRYPTO_LIBRARY)
