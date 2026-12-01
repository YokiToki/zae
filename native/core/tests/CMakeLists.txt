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
