# Тесты реестра сетевого состояния.
#
# Тесты не требуют прав root и не меняют состояние системы: платформенный
# слой заменяется подставной реализацией в памяти.
#
# Тест собирает реестр напрямую из исходников, а не через zae_core: так он
# проверяет модуль независимо от состава библиотеки и собирается даже до
# добавления network_registry.cpp в zae_core.

add_executable(zae_network_registry_test
    network_registry_test.cpp
    "${CMAKE_CURRENT_SOURCE_DIR}/../network_registry.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/../config_validator.cpp"
)

target_include_directories(zae_network_registry_test PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../include"
)

target_compile_features(zae_network_registry_test PRIVATE cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_network_registry_test PRIVATE Threads::Threads)

add_test(NAME network_registry COMMAND zae_network_registry_test)

# --- Тест эффективной конфигурации туннеля ----------------------------------
#
# Тест собирает конфигурацию ядра теми же обратными вызовами, которыми ядро
# передаёт разобранные push-опции, и проверяет перенос в платформенную форму.

add_executable(zae_tunnel_config_test
    tunnel_config_test.cpp
    "${CMAKE_CURRENT_SOURCE_DIR}/../tunnel_config.cpp"
)

target_include_directories(zae_tunnel_config_test PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../include"
)

target_compile_features(zae_tunnel_config_test PRIVATE cxx_std_20)

# Заголовки ядра OpenVPN 3 требуют тех же определений, что и у самого ядра.
target_link_libraries(zae_tunnel_config_test PRIVATE zae_openvpn3_flags)

add_test(NAME tunnel_config COMMAND zae_tunnel_config_test)

# --- Тест сверки состояния сети ---------------------------------------------
#
# Проверяется реакция на смену сети: маршруты и DNS туннеля восстанавливаются,
# а если это невозможно — возвращается ошибка с понятной причиной. Платформенные
# слои заменены подставными реализациями, поэтому тест не трогает систему.

add_executable(zae_network_state_reconciler_test
    network_state_reconciler_test.cpp
)

target_include_directories(zae_network_state_reconciler_test PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../include"
)

target_compile_features(zae_network_state_reconciler_test PRIVATE cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_network_state_reconciler_test PRIVATE
    Threads::Threads
    zae_core
)

add_test(NAME network_state_reconciler COMMAND zae_network_state_reconciler_test)

# --- Тест порядка отключения туннелей ---------------------------------------
#
# Проверяется порядок остановки (split-туннели первыми, полный туннель
# последним) и обработка конфликтующего push-маршрута: занятый маршрут не
# применяется, но туннели при этом не отключаются.

add_executable(zae_tunnel_shutdown_order_test
    tunnel_shutdown_order_test.cpp
)

target_include_directories(zae_tunnel_shutdown_order_test PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../include"
)

target_compile_features(zae_tunnel_shutdown_order_test PRIVATE cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_tunnel_shutdown_order_test PRIVATE
    Threads::Threads
    zae_core
    zae_openvpn3_static
)

add_test(NAME tunnel_shutdown_order COMMAND zae_tunnel_shutdown_order_test)

# --- Тест жизненного цикла сессии -------------------------------------------
#
# Тест проверяет остановку сессии из чужого потока, упорядоченную доставку
# событий единым потоком и потокобезопасное чтение счётчиков.

add_executable(zae_session_lifecycle_test
    session_lifecycle_test.cpp
    "${CMAKE_CURRENT_SOURCE_DIR}/../../stress/resource_probe.cpp"
)

target_include_directories(zae_session_lifecycle_test PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../include"
    "${CMAKE_CURRENT_SOURCE_DIR}/../../stress"
)

target_compile_features(zae_session_lifecycle_test PRIVATE cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_session_lifecycle_test PRIVATE
    Threads::Threads
    zae_core
    zae_openvpn3_static
)

if(APPLE)
    # libproc содержит proc_pidinfo(), которым считаются открытые
    # файловые дескрипторы.
    target_link_libraries(zae_session_lifecycle_test PRIVATE proc)
endif()

add_test(NAME session_lifecycle COMMAND zae_session_lifecycle_test)

# --- Тест сетевых гарантий ---------------------------------------------------
#
# Проверяются три защиты: исключение утечек DNS, kill switch (блокировка
# трафика при потере туннеля) и политика IPv6. Решения принимает чистая
# логика, платформенный слой pf заменён подставной реализацией, поэтому
# тест не требует прав root и не меняет состояние системы.

add_executable(zae_network_safety_test
    network_safety_test.cpp
    "${CMAKE_CURRENT_SOURCE_DIR}/../network_safety.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/../mac_kill_switch.cpp"
    "${CMAKE_CURRENT_SOURCE_DIR}/../config_validator.cpp"
)

target_include_directories(zae_network_safety_test PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../include"
)

target_compile_features(zae_network_safety_test PRIVATE cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_network_safety_test PRIVATE
    Threads::Threads
    zae_core
)

add_test(NAME network_safety COMMAND zae_network_safety_test)
