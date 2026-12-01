# Общий нативный слой ZAE.
#
# Собирается в статическую библиотеку и используется как привилегированным
# помощником macOS, так и JNI-обвязкой Android.

add_library(zae_core STATIC
    session.cpp
    session_manager.cpp
    config_validator.cpp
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
    # Патч ZAE в макете туннеля macOS обращается к реализации управления DNS.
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
# Ядро OpenVPN 3 применяет DNS через динамическое хранилище, и macOS 27
# откатывает такую запись. Поэтому патч ZAE в макете туннеля macOS вызывает
# реализацию из этой библиотеки: она меняет конфигурацию primary-сетевого
# сервиса через SystemConfiguration и восстанавливает её при разрыве.
#
# Библиотека намеренно не включает заголовки ядра OpenVPN 3: она собирается
# в отдельную единицу трансляции, где макросы логирования ядра не определены.
# Связь с ядром идёт через функции apply()/restore() без core-зависимостей.
#
# Библиотека подключается после zae_openvpn3_static: символ вызывается из
# объектов ядра, и при статической линковке он должен разрешаться позже.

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

# --- Интеграционный smoke-тест ---------------------------------------------

add_executable(zae_smoke_test smoke_test.cpp)
target_link_libraries(zae_smoke_test PRIVATE
    zae_core
    zae_openvpn3_static
    zae_mac_dns
)

enable_testing()
add_test(NAME native_smoke COMMAND zae_smoke_test)