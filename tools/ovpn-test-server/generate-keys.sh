#!/usr/bin/env bash
# Генерация ключевого материала для тестового OpenVPN-сервера ZAE.
#
# Создаёт (в каталоге keys/):
#   ca.crt / ca.key          — статический CA
#   server.crt / server.key  — сертификат и ключ сервера (serverAuth)
#   client.crt / client.key  — сертификат и ключ клиента (clientAuth)
#   tls-crypt.key            — статический ключ шифрования control-канала
#   otp.txt                  — секрет для dynamic challenge (OTP)
#
# Скрипт идемпотентен: уже существующие файлы не перегенерируются.
#
# Запуск:
#   ./generate-keys.sh                       # ключи в ./keys рядом со скриптом
#   ./generate-keys.sh /path/to/keys
#   docker run --rm -v "$PWD:/work" -w /work zae-ovpn-test-server generate-keys
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
KEYS_DIR="${1:-${SCRIPT_DIR}/keys}"

# Фиксированные параметры тестового PKI
CA_DAYS=3650
CERT_DAYS=3650
KEY_BITS=2048
CA_SUBJ="/C=RU/O=ZAE Test/CN=ZAE Test CA"
SERVER_SUBJ="/C=RU/O=ZAE Test/CN=zae-test-server"
CLIENT_SUBJ="/C=RU/O=ZAE Test/CN=zae-test-client"

log() { echo "[generate-keys] $*"; }

command -v openssl >/dev/null 2>&1 || {
    echo "Не найден openssl. Используйте docker: docker run --rm -v \"\$PWD:/work\" -w /work zae-ovpn-test-server generate-keys" >&2
    exit 1
}

mkdir -p "${KEYS_DIR}"
chmod 0700 "${KEYS_DIR}"

# Конфигурация openssl с расширениями сертификатов (работает и в OpenSSL, и в LibreSSL)
CNF="$(mktemp)"
trap 'rm -f "${CNF}"' EXIT
cat > "${CNF}" <<'EOF'
[req]
distinguished_name = req_distinguished_name
prompt             = no

[req_distinguished_name]
CN = ZAE Test

[v3_ca]
basicConstraints       = critical, CA:TRUE, pathlen:1
keyUsage               = critical, keyCertSign, cRLSign
subjectKeyIdentifier   = hash

[v3_server]
basicConstraints       = critical, CA:FALSE
keyUsage               = critical, digitalSignature, keyEncipherment
extendedKeyUsage       = serverAuth
subjectKeyIdentifier   = hash
subjectAltName         = @server_alt_names

[server_alt_names]
DNS.1 = localhost
IP.1  = 127.0.0.1

[v3_client]
basicConstraints       = critical, CA:FALSE
keyUsage               = critical, digitalSignature, keyEncipherment
extendedKeyUsage       = clientAuth
subjectKeyIdentifier   = hash
EOF

# Генерация выполняется, только если целевого файла ещё нет
gen_ca() {
    [ -f "${KEYS_DIR}/ca.crt" ] && [ -f "${KEYS_DIR}/ca.key" ] && { log "CA уже существует — пропускаем"; return 0; }
    log "Генерация CA..."
    openssl req -x509 -newkey "rsa:${KEY_BITS}" -sha256 -nodes -days "${CA_DAYS}" \
        -keyout "${KEYS_DIR}/ca.key" -out "${KEYS_DIR}/ca.crt" \
        -config "${CNF}" -extensions v3_ca -subj "${CA_SUBJ}"
}

gen_server() {
    if [ -f "${KEYS_DIR}/server.crt" ] && [ -f "${KEYS_DIR}/server.key" ]; then
        log "Сертификат сервера уже существует — пропускаем"; return 0
    fi
    log "Генерация сертификата сервера..."
    openssl genrsa -out "${KEYS_DIR}/server.key" "${KEY_BITS}"
    openssl req -new -key "${KEYS_DIR}/server.key" -out "${KEYS_DIR}/server.csr" \
        -config "${CNF}" -subj "${SERVER_SUBJ}"
    openssl x509 -req -in "${KEYS_DIR}/server.csr" \
        -CA "${KEYS_DIR}/ca.crt" -CAkey "${KEYS_DIR}/ca.key" -CAcreateserial \
        -out "${KEYS_DIR}/server.crt" -days "${CERT_DAYS}" -sha256 \
        -extfile "${CNF}" -extensions v3_server
    rm -f "${KEYS_DIR}/server.csr"
}

gen_client() {
    if [ -f "${KEYS_DIR}/client.crt" ] && [ -f "${KEYS_DIR}/client.key" ]; then
        log "Сертификат клиента уже существует — пропускаем"; return 0
    fi
    log "Генерация сертификата клиента..."
    openssl genrsa -out "${KEYS_DIR}/client.key" "${KEY_BITS}"
    openssl req -new -key "${KEYS_DIR}/client.key" -out "${KEYS_DIR}/client.csr" \
        -config "${CNF}" -subj "${CLIENT_SUBJ}"
    openssl x509 -req -in "${KEYS_DIR}/client.csr" \
        -CA "${KEYS_DIR}/ca.crt" -CAkey "${KEYS_DIR}/ca.key" -CAcreateserial \
        -out "${KEYS_DIR}/client.crt" -days "${CERT_DAYS}" -sha256 \
        -extfile "${CNF}" -extensions v3_client
    rm -f "${KEYS_DIR}/client.csr"
}

gen_tls_crypt() {
    if [ -f "${KEYS_DIR}/tls-crypt.key" ]; then
        log "Ключ tls-crypt уже существует — пропускаем"; return 0
    fi
    if command -v openvpn >/dev/null 2>&1; then
        log "Генерация статического ключа tls-crypt (openvpn --genkey)..."
        openvpn --genkey secret "${KEYS_DIR}/tls-crypt.key"
        return 0
    fi
    # Fallback для хостов без openvpn: формат файла статического ключа
    # OpenVPN ("-----BEGIN OpenVPN Static key V1-----", 256 байт в hex).
    log "openvpn не найден — генерируем статический ключ tls-crypt через openssl"
    {
        printf '#\n# 2048 bit OpenVPN static key\n#\n'
        printf '%s\n' '-----BEGIN OpenVPN Static key V1-----'
        openssl rand -hex 256 | fold -w 32
        printf '%s\n' '-----END OpenVPN Static key V1-----'
    } > "${KEYS_DIR}/tls-crypt.key"
}

gen_dh_params() {
    if [ -f "${KEYS_DIR}/dh.pem" ]; then
        log "DH-параметры уже существуют — пропускаем"; return 0
    fi
    log "Генерация DH-параметров (2048 бит, может занять до минуты)..."
    openssl dhparam -out "${KEYS_DIR}/dh.pem" 2048
}

gen_otp_secret() {
    if [ -f "${KEYS_DIR}/otp.txt" ]; then
        log "Секрет OTP уже существует — пропускаем"; return 0
    fi
    log "Генерация секрета OTP..."
    secret=""
    if openssl rand -base32 20 > "${KEYS_DIR}/otp.txt" 2>/dev/null; then
        secret=$(tr -d ' \t\r\n' < "${KEYS_DIR}/otp.txt")
    fi
    if [ -z "${secret}" ]; then
        # В некоторых сборках openssl нет -base32 — используем hex
        openssl rand -hex 20 | tr -d ' \t\r\n' > "${KEYS_DIR}/otp.txt"
        secret=$(cat "${KEYS_DIR}/otp.txt")
    fi
    # Приводим к uppercase-base32 без переводов строк
    printf '%s\n' "${secret}" | tr -d ' \t\r\n' | tr 'a-z' 'A-Z' > "${KEYS_DIR}/otp.txt"
    chmod 0600 "${KEYS_DIR}/otp.txt"
}

gen_ca
gen_server
gen_client
gen_tls_crypt
gen_dh_params
gen_otp_secret

# Права доступа: приватные ключи — только для владельца
chmod 0600 "${KEYS_DIR}"/*.key "${KEYS_DIR}/otp.txt" 2>/dev/null || true
chmod 0644 "${KEYS_DIR}/ca.crt" "${KEYS_DIR}/server.crt" "${KEYS_DIR}/client.crt" 2>/dev/null || true

log "Готово. Файлы в ${KEYS_DIR}:"
ls -1 "${KEYS_DIR}"
