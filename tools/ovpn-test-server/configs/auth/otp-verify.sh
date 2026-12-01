#!/bin/sh
# Auth-хук OpenVPN для варианта "OTP": username/password + dynamic challenge.
#
# Работает в двух режимах (переменная окружения script_type):
#   user-pass-verify  — проверка логина/пароля по users.txt и отправка
#                        клиенту challenge (auth-pending, метод crtext);
#   client-crresponse — проверка ответа клиента на challenge: ответ должен
#                        совпадать с текущим TOTP-кодом из otp.txt.
#
# Секрет OTP: /etc/openvpn/keys/otp.txt (генерируется generate-keys.sh).
set -eu

AUTH_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$AUTH_DIR/auth-common.sh"

OTP_FILE=${ZAE_OTP_FILE:-/etc/openvpn/keys/otp.txt}
OTP_TIMEOUT=${ZAE_OTP_TIMEOUT:-60}
OTP_PROMPT=${ZAE_OTP_PROMPT:-Enter OTP code}

case "${script_type:-}" in
    user-pass-verify)
        creds_file=${1:-}
        if ! zae_check_userpass "$creds_file"; then
            zae_fail "Invalid username or password"
            exit 1
        fi
        secret=$(tr -d ' \t\r\n' < "$OTP_FILE")
        current=$(python3 "$AUTH_DIR/totp.py" current "$secret")
        submitted=$(sed -n '2p' "$creds_file")
        # Fallback для клиентов без поддержки crtext: OTP передан паролем
        if [ "$submitted" = "$current" ]; then
            zae_log "OTP принят в качестве пароля (fallback)"
            exit 0
        fi
        zae_send_challenge "$OTP_PROMPT" "$OTP_TIMEOUT"
        zae_log "Отправлен dynamic challenge, ожидается OTP от клиента"
        exit 2
        ;;
    client-crresponse)
        response_file=${1:-}
        response=$(zae_decode_response "$response_file")
        secret=$(tr -d ' \t\r\n' < "$OTP_FILE")
        if python3 "$AUTH_DIR/totp.py" verify "$secret" "$response"; then
            zae_auth_result 1
            zae_log "OTP принят"
        else
            zae_auth_result 0
            zae_log "OTP отклонён"
        fi
        exit 0
        ;;
    *)
        zae_log "Неизвестный script_type: ${script_type:-<пусто>}"
        exit 1
        ;;
esac
