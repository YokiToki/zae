# Применение патчей ZAE к исходникам ядра OpenVPN 3 Core.
#
# Подмодуль native/openvpn3 остаётся в состоянии upstream: патчи хранятся
# отдельно (native/patches/openvpn3) и применяются к рабочему дереву
# подмодуля на этапе конфигурации CMake.
#
# Применение идемпотентно: если патч уже применён (git apply --reverse
# проходит без ошибок), он пропускается. Поэтому скрипт можно запускать
# повторно, не сбрасывая подмодуль.
#
# Вызывается из native/cmake/dependencies.cmake.

if(NOT DEFINED OPENVPN3_SOURCE_DIR OR NOT DEFINED OPENVPN3_PATCH_DIR)
    message(FATAL_ERROR "OPENVPN3_SOURCE_DIR и OPENVPN3_PATCH_DIR должны быть заданы")
endif()

# Блокировка на время применения патчей.
#
# Один и тот же подмодуль правится несколькими процессами CMake сразу:
# при сборке Android Gradle запускает конфигурацию для каждого ABI
# параллельно, и каждый из них применяет патчи к общему рабочему дереву
# подмодуля. Без блокировки один процесс переписывает файл, пока второй
# читает его, — патч не применяется, и сборка падает с сообщением
# «patch does not apply».
#
# Блокировка живёт в каталоге native рядом с подмодулем: сам подмодуль
# остаётся нетронутым, в нём появляются только изменения от патчей.
file(LOCK "${OPENVPN3_SOURCE_DIR}/../.zae-patch.lock" GUARD PROCESS TIMEOUT 300
     RESULT_VARIABLE lock_result)
if(NOT lock_result EQUAL 0)
    message(FATAL_ERROR
        "Не удалось получить блокировку применения патчей (${lock_result}). "
        "Другой процесс уже правит подмодуль.")
endif()

file(GLOB OPENVPN3_PATCHES "${OPENVPN3_PATCH_DIR}/*.patch")
list(LENGTH OPENVPN3_PATCHES OPENVPN3_PATCH_COUNT)

foreach(patch IN LISTS OPENVPN3_PATCHES)
    get_filename_component(patch_name "${patch}" NAME)

    # Патч уже применён?
    execute_process(
        COMMAND git apply --reverse --check ${patch}
        WORKING_DIRECTORY "${OPENVPN3_SOURCE_DIR}"
        RESULT_VARIABLE reverse_result
        OUTPUT_QUIET
        ERROR_QUIET
    )
    if(reverse_result EQUAL 0)
        message(STATUS "Патч OpenVPN 3 уже применён: ${patch_name}")
        continue()
    endif()

    message(STATUS "Применяем патч OpenVPN 3: ${patch_name}")
    execute_process(
        COMMAND git apply --check ${patch}
        WORKING_DIRECTORY "${OPENVPN3_SOURCE_DIR}"
        RESULT_VARIABLE check_result
        OUTPUT_VARIABLE check_output
        ERROR_VARIABLE check_output
    )
    if(NOT check_result EQUAL 0)
        message(FATAL_ERROR "Патч ${patch_name} не применим:\n${check_output}")
    endif()

    execute_process(
        COMMAND git apply ${patch}
        WORKING_DIRECTORY "${OPENVPN3_SOURCE_DIR}"
        RESULT_VARIABLE apply_result
        OUTPUT_VARIABLE apply_output
        ERROR_VARIABLE apply_output
    )
    if(NOT apply_result EQUAL 0)
        # Патч мог применить другой процесс между проверкой и применением.
        # Если он уже применён, всё в порядке.
        execute_process(
            COMMAND git apply --reverse --check ${patch}
            WORKING_DIRECTORY "${OPENVPN3_SOURCE_DIR}"
            RESULT_VARIABLE recheck_result
            OUTPUT_QUIET
            ERROR_QUIET
        )
        if(recheck_result EQUAL 0)
            message(STATUS "Патч OpenVPN 3 применён параллельно: ${patch_name}")
            continue()
        endif()
        message(FATAL_ERROR "Не удалось применить патч ${patch_name}:\n${apply_output}")
    endif()
endforeach()

message(STATUS "Патчей OpenVPN 3 в наборе: ${OPENVPN3_PATCH_COUNT}")
