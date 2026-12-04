#!/usr/bin/env bash
# Генерация клиентских .ovpn-профилей для тестового OpenVPN-сервера ZAE.
#
# Профили содержат встроенные ключи (CA, клиентский сертификат и ключ,
# tls-crypt), поэтому готовы к использованию без внешних файлов.
#
# Использование:
#   ./generate-client-profiles.sh                # profiles/ рядом со скриптом
#   ./generate-client-profiles.sh /path/to/dir   # ожидается структура keys/ и configs/client/
#   docker run --rm -v "$PWD:/work" -w /work zae-ovpn-test-server generate-client-profiles
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BASE_DIR="${1:-${SCRIPT_DIR}}"

KEYS_DIR="${BASE_DIR}/keys"
TEMPLATES_DIR="${BASE_DIR}/configs/client"
OUT_DIR="${BASE_DIR}/profiles"
REMOTE="${ZAE_OVPN_REMOTE:-127.0.0.1}"
STATIC_RESPONSE_FILE="${BASE_DIR}/configs/static-challenge.txt"

log() { echo "[generate-client-profiles] $*"; }

for f in ca.crt server.crt client.crt client.key tls-crypt.key; do
    if [ ! -f "${KEYS_DIR}/${f}" ]; then
        echo "Нет ключа ${KEYS_DIR}/${f}. Сначала выполните generate-keys.sh" >&2
        exit 1
    fi
done

if [ ! -d "${TEMPLATES_DIR}" ]; then
    echo "Нет каталога шаблонов ${TEMPLATES_DIR}" >&2
    exit 1
fi

mkdir -p "${OUT_DIR}"

CA_CONTENT="$(cat "${KEYS_DIR}/ca.crt")"
CERT_CONTENT="$(cat "${KEYS_DIR}/client.crt")"
KEY_CONTENT="$(cat "${KEYS_DIR}/client.key")"
TLS_CRYPT_CONTENT="$(cat "${KEYS_DIR}/tls-crypt.key")"
STATIC_RESPONSE="$(tr -d ' \t\r\n' < "${STATIC_RESPONSE_FILE}" 2>/dev/null || echo 'zae-static-response')"

# Подстановка плейсхолдеров без sed (значения многострочные и содержат '/')
render() {
    local tmpl="$1" out="$2" port="$3"
    local line
    while IFS= read -r line || [ -n "${line}" ]; do
        line="${line//@CA@/${CA_CONTENT}}"
        line="${line//@CLIENT_CRT@/${CERT_CONTENT}}"
        line="${line//@CLIENT_KEY@/${KEY_CONTENT}}"
        line="${line//@TLS_CRYPT@/${TLS_CRYPT_CONTENT}}"
        line="${line//@STATIC_RESPONSE@/${STATIC_RESPONSE}}"
        line="${line//@REMOTE@/${REMOTE}}"
        line="${line//@PORT@/${port}}"
        printf '%s\n' "${line}"
    done < "${tmpl}" > "${out}"
    chmod 0600 "${out}"
}

# Сдвиг портов: позволяет поднять вторую копию сервера рядом с уже
# работающей (например, для изолированной проверки e2e). Значение 0 —
# порты по умолчанию.
PORT_OFFSET="${ZAE_OVPN_PORT_OFFSET:-0}"

gen_profile() {
    local name="$1" port="$2"
    local tmpl="${TEMPLATES_DIR}/client-${name}.ovpn.tmpl"
    local out="${OUT_DIR}/client-${name}.ovpn"
    if [ ! -f "${tmpl}" ]; then
        echo "Нет шаблона ${tmpl}" >&2
        exit 1
    fi
    render "${tmpl}" "${out}" "$((port + PORT_OFFSET))"
    log "Создан ${out} (remote ${REMOTE}:$((port + PORT_OFFSET)))"
}

gen_profile "userpass" 1194
gen_profile "static-challenge" 1195
gen_profile "otp" 1196

log "Готово. Профили в ${OUT_DIR}:"
ls -1 "${OUT_DIR}"
