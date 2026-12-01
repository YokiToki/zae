#!/bin/sh
# Auth-хук OpenVPN для варианта "username/password".
#
# Серверный аналог директивы auth-user-pass: OpenVPN 2.x не умеет читать
# файл пользователей на стороне сервера напрямую, поэтому проверка логина и
# пароля выполняется скриптом.
#
# Формат файла пользователей (configs/users.txt):
#   1-я строка — username
#   2-я строка — password
#
# Режим: script_type=user-pass-verify, argv[1] — временный файл с credentials.
set -eu

AUTH_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
. "$AUTH_DIR/auth-common.sh"

case "${script_type:-}" in
    user-pass-verify)
        creds_file=${1:-}
        if zae_check_userpass "${creds_file}"; then
            zae_log "Аутентификация успешна"
            exit 0
        fi
        zae_fail "Invalid username or password"
        exit 1
        ;;
    *)
        zae_log "Неизвестный script_type: ${script_type:-<пусто>}"
        exit 1
        ;;
esac
