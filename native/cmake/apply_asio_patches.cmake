# Применение патчей upstream к asio.
#
# Ядро OpenVPN 3 Core требует пропатченную asio: патчи лежат в подмодуле
# native/openvpn3/deps/asio/patches и должны быть применены ДО сборки.
#
# Вызывается через FetchContent_Declare(PATCH_COMMAND ...).

if(NOT DEFINED ASIO_SOURCE_DIR OR NOT DEFINED ASIO_PATCH_DIR)
    message(FATAL_ERROR "ASIO_SOURCE_DIR и ASIO_PATCH_DIR должны быть заданы")
endif()

file(GLOB ASIO_PATCHES "${ASIO_PATCH_DIR}/*.patch")
list(LENGTH ASIO_PATCHES ASIO_PATCH_COUNT)

if(ASIO_PATCH_COUNT EQUAL 0)
    message(FATAL_ERROR "Патчи asio не найдены в ${ASIO_PATCH_DIR}")
endif()

foreach(patch IN LISTS ASIO_PATCHES)
    get_filename_component(patch_name "${patch}" NAME)
    message(STATUS "Применяем патч asio: ${patch_name}")
    execute_process(
        COMMAND git apply --directory=${ASIO_SOURCE_DIR} --unsafe-path ${patch}
        WORKING_DIRECTORY "${CMAKE_BINARY_DIR}"
        RESULT_VARIABLE patch_result
        OUTPUT_VARIABLE patch_output
        ERROR_VARIABLE patch_output
    )
    if(NOT patch_result EQUAL 0)
        message(FATAL_ERROR "Не удалось применить патч ${patch_name}:\n${patch_output}")
    endif()
endforeach()

message(STATUS "Применено патчей asio: ${ASIO_PATCH_COUNT}")
