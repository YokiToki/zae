# Привилегированный помощник macOS.
#
# Устанавливается в /Library/PrivilegedHelperTools/zae-helper
# и запускается через launchd как LaunchDaemon.

add_executable(zae-helper
    main.cpp
    network_state.cpp
    ipc_service.cpp
)

# zae_mac_dns подключается последним: патч ядра обращается к реализации
# управления DNS, символ должен разрешаться после объектов ядра.
target_link_libraries(zae-helper PRIVATE zae_ipc zae_core zae_openvpn3_static zae_mac_dns)

target_compile_definitions(zae-helper PRIVATE
    ZAE_HELPER_VERSION="0.1.0"
    ZAE_HELPER_SOCKET_PATH="/var/run/zae/helper.sock"
)

set_target_properties(zae-helper PROPERTIES
    OUTPUT_NAME "zae-helper"
)
