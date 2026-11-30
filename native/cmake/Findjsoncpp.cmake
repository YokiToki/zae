# Find-модуль для jsoncpp.
#
# Ядро OpenVPN 3 Core вызывает find_package(jsoncpp CONFIG) и ожидает таргет
# JsonCpp::JsonCpp. jsoncpp собирается из исходников через FetchContent с
# включённым JSONCPP_WITH_CMAKE_PACKAGE, поэтому конфигурационный пакет
# доступен автоматически.

include(FindPackageHandleStandardArgs)

if(TARGET JsonCpp::JsonCpp)
    find_package_handle_standard_args(jsoncpp DEFAULT_MSG)
    return()
endif()

find_path(JSONCPP_INCLUDE_DIR NAMES json/json.h)
find_library(JSONCPP_LIBRARY NAMES jsoncpp)

find_package_handle_standard_args(jsoncpp DEFAULT_MSG JSONCPP_LIBRARY JSONCPP_INCLUDE_DIR)

if(jsoncpp_FOUND AND NOT TARGET JsonCpp::JsonCpp)
    add_library(JsonCpp::JsonCpp UNKNOWN IMPORTED)
    set_target_properties(JsonCpp::JsonCpp PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${JSONCPP_INCLUDE_DIR}"
        IMPORTED_LOCATION "${JSONCPP_LIBRARY}")
endif()

mark_as_advanced(JSONCPP_INCLUDE_DIR JSONCPP_LIBRARY)
