# Слой защищённого IPC-протокола версии 1.
#
# Библиотека содержит протокол (кадры, транспорт), серверную часть
# (приём подключений, ограничения, аудит) и клиентскую часть.
# Используется привилегированным помощником macOS и приложением.

add_library(zae_ipc STATIC
    frame.cpp
    transport.cpp
    redaction.cpp
    logging.cpp
    config_policy.cpp
    server.cpp
    client.cpp
)

target_include_directories(zae_ipc PUBLIC
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_features(zae_ipc PUBLIC cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_ipc PUBLIC zae_core Threads::Threads)

# --- Проверочные сценарии IPC-протокола -------------------------------------

add_executable(zae_ipc_test ipc_test.cpp)
target_link_libraries(zae_ipc_test PRIVATE zae_ipc)

enable_testing()

foreach(case
    version-mismatch
    oversized-frame
    rate-limit
    forbidden-directive
    secrets-redaction
    client-sessions
    peer-uid-check
    client-burst
)
    add_test(NAME ipc_${case} COMMAND zae_ipc_test ${case})
endforeach()
