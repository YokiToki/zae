# Фиксация версий и контрольных сумм нативных зависимостей.
#
# Версии и SHA256 взяты из upstream `deps/lib-versions` ядра OpenVPN 3 Core
# (release/3.11.8) и проверены повторным скачиванием: это те версии, с которыми
# ядро фактически собирается и тестируется upstream.
#
# Любое изменение версии требует обновления хэша и проверки сборки.

set(ASIO_VERSION "asio-1-24-0")
set(ASIO_URL "https://github.com/chriskohlhoff/asio/archive/${ASIO_VERSION}.tar.gz")
set(ASIO_SHA256 "cbcaaba0f66722787b1a7c33afe1befb3a012b5af3ad7da7ff0f6b8c9b7a8a5b")

set(LZ4_VERSION "1.8.3")
set(LZ4_URL "https://github.com/lz4/lz4/archive/v${LZ4_VERSION}.tar.gz")
set(LZ4_SHA256 "33af5936ac06536805f9745e0b6d61da606a1f8b4cc5c04dd3cbaca3b9b4fc43")

# mbedTLS — крипто-бэкенд по умолчанию.
#
# Версия 3.6.4 выбрана по результатам замера (native/bench/crypto_bench.cpp,
# macOS arm64, пакет 1500 байт): на Apple Silicon AES-GCM выдаёт ~18.6 Гбит/с
# против ~1.8 Гбит/с у 2.28.4, потому что 3.x задействует крипто-расширения
# ARMv8 (AESCE). Разница в 10 раз критична для Android TV, где процессор
# слабее.
#
# upstream OpenVPN 3 Core (release/3.11.8) собирается с 2.28.4, но также
# поддерживает 3.x: коммит ee481a02 («mbedTLS: Always call
# mbedtls_ssl_set_hostname») устраняет несовместимость с новыми версиями
# mbedTLS. Этот же эффект достигается в zae без правки подмодуля — через
# опцию MBEDTLS_SSL_CLI_ALLOW_WEAK_CERTIFICATE_VERIFICATION_WITHOUT_HOSTNAME
# (native/cmake/mbedtls_user_config.h).
#
# Используется релизный архив с сайта mbedTLS: в него включён подмодуль
# framework, без которого сборка невозможна.
set(MBEDTLS_VERSION "3.6.4" CACHE STRING "Версия mbedTLS")
set(MBEDTLS_URL "https://github.com/Mbed-TLS/mbedtls/releases/download/mbedtls-${MBEDTLS_VERSION}/mbedtls-${MBEDTLS_VERSION}.tar.bz2"
    CACHE STRING "URL архива mbedTLS")
set(MBEDTLS_SHA256 "ec35b18a6c593cf98c3e30db8b98ff93e8940a8c4e690e66b41dfc011d678110"
    CACHE STRING "SHA256 архива mbedTLS")

# jsoncpp: upstream закрепляет 1.8.4, но эта версия жёстко включает
# -Werror=conversion для Clang и не собирается современными компиляторами
# (AppleClang 21). Используется 1.9.6 — API-совместимая версия с исправлениями.
set(JSONCPP_VERSION "1.9.6")
set(JSONCPP_URL "https://github.com/open-source-parsers/jsoncpp/archive/${JSONCPP_VERSION}.tar.gz")
set(JSONCPP_SHA256 "f93b6dd7ce796b13d02c108bc9f79812245a82e577581c4c9aabe57075c90ea2")

set(XXHASH_VERSION "0.8.0")
set(XXHASH_URL "https://github.com/Cyan4973/xxHash/archive/v${XXHASH_VERSION}.tar.gz")
set(XXHASH_SHA256 "7054c3ebd169c97b64a92d7b994ab63c70dd53a06974f1f630ab782c28db0f4f")

# Версия подмодуля ядра OpenVPN 3 Core.
set(OPENVPN3_GIT_REPOSITORY "https://github.com/OpenVPN/openvpn3.git")
set(OPENVPN3_GIT_TAG "release/3.11.8")
set(OPENVPN3_GIT_COMMIT "4f3bdef73245d4ee9e8216c5d65baccc9568f6ef")
