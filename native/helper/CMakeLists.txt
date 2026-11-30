# Привилегированный помощник macOS.
#
# Устанавливается в /Library/PrivilegedHelperTools/zae-helper
# и запускается через launchd как LaunchDaemon.

add_executable(zae-helper main.cpp)

target_link_libraries(zae-helper PRIVATE zae_core zae_openvpn3_static)

target_compile_definitions(zae-helper PRIVATE
    ZAE_HELPER_VERSION="0.1.0"
    ZAE_HELPER_SOCKET_PATH="/var/run/zae/helper.sock"
)

set_target_properties(zae-helper PROPERTIES
    OUTPUT_NAME "zae-helper"
)
