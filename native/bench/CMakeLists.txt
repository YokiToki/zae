# Бенчмарк крипто-бэкендов.
#
# Собирается один раз на каждый вариант крипто-бэкенда (mbedTLS и OpenSSL),
# поэтому использует те же флаги и include-пути, что и ядро.

add_executable(zae_crypto_bench crypto_bench.cpp)

target_compile_features(zae_crypto_bench PRIVATE cxx_std_20)

target_link_libraries(zae_crypto_bench PRIVATE zae_openvpn3_flags)

if(APPLE)
    find_library(ZAE_BENCH_FOUNDATION CoreFoundation)
    find_library(ZAE_BENCH_IOKIT IOKit)
    find_library(ZAE_BENCH_CORESERVICES CoreServices)
    find_library(ZAE_BENCH_SYSTEMCONFIGURATION SystemConfiguration)
    target_link_libraries(zae_crypto_bench PRIVATE
        ${ZAE_BENCH_FOUNDATION}
        ${ZAE_BENCH_IOKIT}
        ${ZAE_BENCH_CORESERVICES}
        ${ZAE_BENCH_SYSTEMCONFIGURATION}
    )
endif()
