#!/bin/sh
# Auth-хук OpenVPN для варианта "static challenge": username/password плюс
# статический challenge — клиент должен ответить фиксированной строкой.
#
# Работает в двух режимах (переменная окружения script_type):
#   user-pass-verify  — проверка логина/пароля по users.txt и отправка
#                        клиенту challenge (auth-pending, метод crtext);
#   client-crresponse — проверка ответа клиента: он должен совпадать
#                        с содержимым static-challenge.txt.
set -eu

AUTH_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$AUTH_DIR/auth-common.sh"

STATIC_FILE=${ZAE_STATIC_FILE:-/etc/openvpn/static-challenge.txt}
CHALLENGE_TIMEOUT=${ZAE_CHALLENGE_TIMEOUT:-60}
CHALLENGE_PROMPT=${ZAE_CHALLENGE_PROMPT:-Enter static challenge response}

case "${script_type:-}" in
    user-pass-verify)
        creds_file=${1:-}
        if ! zae_check_userpass "$creds_file"; then
            zae_fail "Invalid username or password"
            exit 1
        fi
        expected=$(tr -d ' \t\r\n' < "$STATIC_FILE")
        submitted=$(sed -n '2p' "$creds_file")
        # Fallback для клиентов без поддержки crtext: ответ передан паролем
        if [ "$submitted" = "$expected" ]; then
            zae_log "Статический ответ принят в качестве пароля (fallback)"
            exit 0
        fi
        zae_send_challenge "$CHALLENGE_PROMPT" "$CHALLENGE_TIMEOUT"
        zae_log "Отправлен static challenge, ожидается ответ клиента"
        exit 2
        ;;
    client-crresponse)
        response_file=${1:-}
        response=$(zae_decode_response "$response_file")
        expected=$(tr -d ' \t\r\n' < "$STATIC_FILE")
        if [ "$response" = "$expected" ]; then
            zae_auth_result 1
            zae_log "Статический ответ принят"
        else
            zae_auth_result 0
            zae_log "Статический ответ отклонён"
        fi
        exit 0
        ;;
    *)
        zae_log "Неизвестный script_type: ${script_type:-<пусто>}"
        exit 1
        ;;
esac
