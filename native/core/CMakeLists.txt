# Общий нативный слой ZAE.
#
# Собирается в статическую библиотеку и используется как привилегированным
# помощником macOS, так и JNI-обвязкой Android.

add_library(zae_core STATIC
    session.cpp
    session_manager.cpp
    config_validator.cpp
    event_dispatcher.cpp
    tunnel_config.cpp
    mac_tun_adapter.cpp
    network_registry.cpp
    mac_network_backend.cpp
    mac_network_state_provider.cpp
    route_manager.cpp
    dns_manager.cpp
    network_state_reconciler.cpp
    network_safety.cpp
    mac_kill_switch.cpp
)

target_include_directories(zae_core PUBLIC
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_features(zae_core PUBLIC cxx_std_20)

find_package(Threads REQUIRED)
target_link_libraries(zae_core PUBLIC Threads::Threads)

# Исходники zae_core используют заголовки ядра OpenVPN 3 (openvpn/..., client/...),
# поэтому к нему подключаются те же include-пути и определения, что и у ядра.
target_link_libraries(zae_core PUBLIC zae_openvpn3_flags)

# --- Ядро OpenVPN 3 Core ---------------------------------------------------
#
# Ядро собрано как отдельная статическая библиотека. Файлы ядра компилируются
# вместе с нашим кодом (upstream требует единых compile definitions для всех
# единиц трансляции), поэтому исходники добавляются к цели напрямую.
#
# Определения и include-пути повторяют upstream cmake/findcoredeps.cmake.

if(NOT OPENVPN3_SOURCE_DIR)
    message(FATAL_ERROR "OPENVPN3_SOURCE_DIR не задан")
endif()

set(OPENVPN3_CORE_SOURCES
    "${OPENVPN3_SOURCE_DIR}/openvpn/crypto/data_epoch.cpp"
    "${OPENVPN3_SOURCE_DIR}/client/ovpncli.cpp"
)

if(APPLE)
    find_library(ZAE_CORE_FOUNDATION CoreFoundation)
    find_library(ZAE_IOKIT IOKit)
    find_library(ZAE_CORESERVICES CoreServices)
    find_library(ZAE_SYSTEMCONFIGURATION SystemConfiguration)
endif()

# Целевой объект ядра: те же флаги, что и у клиента upstream.
#
# Общие настройки вынесены в INTERFACE-таргет zae_openvpn3_flags: единицы
# трансляции ядра и наш код должны собираться с одинаковыми макросами,
# иначе не совпадут ABI и объявления типов (openvpn_io, in_addr и т.п.).
add_library(zae_openvpn3_flags INTERFACE)

target_include_directories(zae_openvpn3_flags INTERFACE
    "${OPENVPN3_SOURCE_DIR}"
    # Заголовки нативного слоя ZAE (управление DNS на macOS).
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

# Каталог xxHash должен идти ПЕРЕД каталогом lz4.
#
# lz4 1.8.3 поставляет собственную копию xxhash (версия 0.6.2) в lib/.
# Ядро требует xxHash ≥ 0.7.0, поэтому при обратном порядке include-путей
# подхватывается старая копия из lz4 и сборка падает на проверке версии.
target_include_directories(zae_openvpn3_flags BEFORE INTERFACE
    "${XXHASH_INCLUDE_DIR}"
)

target_compile_definitions(zae_openvpn3_flags INTERFACE
    ASIO_STANDALONE
    USE_ASIO
    HAVE_LZ4
    # JSON и xxHash включаются так же, как в upstream-сборке агента macOS:
    # без них отключается разбор push-опций DNS и хеширование.
    HAVE_JSONCPP
    HAVE_XXHASH
)

# --- Режим сборки туннеля ----------------------------------------------------
#
# Ядро умеет три способа создать тун-интерфейс:
#
#   * OPENVPN_EXTERNAL_TUN_FACTORY — приложение отдаёт готовый дескриптор
#     и само разбирает push-опции; ядро ничего не интерпретирует;
#   * USE_TUN_BUILDER — ядро разбирает push-опции и передаёт результат
#     приложению через обратные вызовы tun_builder_*;
#   * платформенный бэкенд (openvpn/tun/mac/client/tuncli.hpp для macOS) —
#     ядро само поднимает utun и настраивает сеть.
#
# Upstream включает USE_TUN_BUILDER автоматически только для Android и iOS
# (client/ovpncli.cpp). Для macOS такой режим тоже поддержан: в
# openvpn/client/cliopt.hpp ветка USE_TUN_BUILDER содержит отдельную
# обработку OPENVPN_PLATFORM_MAC (префикс имён utun).
#
# ZAE использует USE_TUN_BUILDER на всех платформах: ядро отвечает за
# разбор и интерпретацию push-опций (адреса, маршруты, DNS, MTU), а
# платформенный адаптер — за применение этих настроек к операционной
# системе. На Android адаптер — VpnService, на macOS — привилегированный
# помощник. Определение ниже включает режим без единой правки в исходниках
# ядра: в client/ovpncli.cpp макрос определяется только для Android и iOS,
# поэтому на macOS наше определение остаётся единственным.
if(APPLE)
    target_compile_definitions(zae_openvpn3_flags INTERFACE USE_TUN_BUILDER)

    # Штатный механизм DNS ядра на macOS (MacDNS) отключается.
    #
    # Он работает в общем с другими клиентами OpenVPN пространстве имён
    # «OpenVPNConnect» и сохраняет исходные адреса DNS в общем словаре
    # primary-сетевого сервиса. Клиенты затирают состояние друг друга: чужой
    # сохранённый ключ приводит к тому, что штатный resetdns стирает
    # ServerAddresses, то есть стирает системный DNS целиком.
    #
    # ZAE применяет DNS самостоятельно (native/core/mac_dns.cpp): адреса
    # пишутся в конфигурацию сетевого сервиса, читаются обратно для проверки
    # и восстанавливаются при разрыве. Отключение оформлено патчем
    # native/patches/openvpn3/0001-disable-upstream-mac-dns.patch.
    target_compile_definitions(zae_openvpn3_flags INTERFACE ZAE_DISABLE_UPSTREAM_MAC_DNS)
endif()

# Крипто-бэкенд выбирается опциями USE_MBEDTLS / USE_OPENSSL так же, как
# в upstream (openvpn3/cmake/findcoredeps.cmake): ядро само выбирает
# реализацию по макросу USE_MBEDTLS / USE_OPENSSL.
if(USE_MBEDTLS)
    target_compile_definitions(zae_openvpn3_flags INTERFACE USE_MBEDTLS)
else()
    target_compile_definitions(zae_openvpn3_flags INTERFACE USE_OPENSSL)
endif()

find_package(asio REQUIRED)
find_package(lz4 REQUIRED)
find_package(jsoncpp REQUIRED)
find_package(xxHash REQUIRED)

target_link_libraries(zae_openvpn3_flags INTERFACE
    asio::asio
    lz4::lz4
    JsonCpp::JsonCpp
    xxHash::xxhash
    Threads::Threads
)

if(USE_MBEDTLS)
    find_package(mbedTLS REQUIRED)
    target_link_libraries(zae_openvpn3_flags INTERFACE mbedTLS::mbedTLS)
else()
    find_package(OpenSSL REQUIRED)
    target_link_libraries(zae_openvpn3_flags INTERFACE OpenSSL::SSL OpenSSL::Crypto)
endif()

if(APPLE)
    target_link_libraries(zae_openvpn3_flags INTERFACE
        ${ZAE_CORE_FOUNDATION}
        ${ZAE_IOKIT}
        ${ZAE_CORESERVICES}
        ${ZAE_SYSTEMCONFIGURATION}
    )
endif()

add_library(zae_openvpn3 OBJECT
    ${OPENVPN3_CORE_SOURCES}
)

target_link_libraries(zae_openvpn3 PRIVATE zae_openvpn3_flags)

# Предупреждения как ошибки upstream отключаются: ядро собрано под более
# новыми компиляторами, чем те, на которых оно разрабатывается.
target_compile_options(zae_openvpn3 PRIVATE -w)

add_library(zae_openvpn3_static STATIC $<TARGET_OBJECTS:zae_openvpn3>)
target_link_libraries(zae_openvpn3_static PUBLIC zae_openvpn3_flags)

# --- Управление системным DNS на macOS ---------------------------------------
#
# Ядро OpenVPN 3 разбирает push-опции DNS самостоятельно (DnsOptionsParser),
# но применять их должно платформенное среды: штатная реализация macOS
# пишет в динамическое хранилище (Setup:/Network/Service/<id>/DNS), а macOS 27
# такую запись откатывает. Поэтому ZAE применяет DNS через конфигурацию
# primary-сетевого сервиса (SystemConfiguration / networksetup) и
# восстанавливает исходные адреса при разрыве.
#
# Библиотека намеренно не включает заголовки ядра OpenVPN 3: она собирается
# в отдельную единицу трансляции, где макросы логирования ядра не определены.
# Связь с ядром идёт через функции apply()/restore() без core-зависимостей.

add_library(zae_mac_dns STATIC
    mac_dns.cpp
)

target_include_directories(zae_mac_dns PUBLIC
    "${CMAKE_CURRENT_SOURCE_DIR}/include"
)

target_compile_features(zae_mac_dns PUBLIC cxx_std_20)

if(APPLE)
    target_link_libraries(zae_mac_dns PUBLIC
        ${ZAE_CORE_FOUNDATION}
        ${ZAE_SYSTEMCONFIGURATION}
    )
endif()

# Сетевой адаптер macOS применяет DNS через эту библиотеку.
target_link_libraries(zae_core PUBLIC zae_mac_dns)

# --- Интеграционный smoke-тест ---------------------------------------------

add_executable(zae_smoke_test smoke_test.cpp)
target_link_libraries(zae_smoke_test PRIVATE
    zae_core
    zae_openvpn3_static
    zae_mac_dns
)

enable_testing()
add_test(NAME native_smoke COMMAND zae_smoke_test)

# --- Тесты реестра сетевого состояния ---------------------------------------

add_subdirectory(tests)