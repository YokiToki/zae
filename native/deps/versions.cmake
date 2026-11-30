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

set(MBEDTLS_VERSION "2.28.4")
set(MBEDTLS_URL "https://github.com/ARMmbed/mbedtls/archive/refs/tags/v${MBEDTLS_VERSION}.tar.gz")
set(MBEDTLS_SHA256 "578c4dcd15bbff3f5cd56aa07cd4f850fc733634e3d5947be4f7157d5bfd81ac")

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
