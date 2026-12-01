#!/bin/sh
# Общие функции для auth-хуков OpenVPN тестового сервера ZAE.
# Подключается через "." из otp-verify.sh и static-challenge-verify.sh.

# Префикс сообщений в лог сервера
zae_log() {
    echo "[$(basename "$0")] $*" >&2
}

# Проверка логина/пароля по файлу пользователей (формат openvpn:
# 1-я строка — username, 2-я строка — password).
# $1 — временный файл с credentials, который openvpn передаёт аргументом.
zae_check_userpass() {
    creds_file="$1"
    users_file="${ZAE_USERS_FILE:-/etc/openvpn/users.txt}"
    if [ ! -r "$creds_file" ] || [ ! -r "$users_file" ]; then
        zae_log "Нет доступа к файлам credentials/users"
        return 1
    fi
    zae_user=$(sed -n '1p' "$creds_file")
    zae_pass=$(sed -n '2p' "$creds_file")
    zae_expected_user=$(sed -n '1p' "$users_file")
    zae_expected_pass=$(sed -n '2p' "$users_file")
    if [ "$zae_user" != "$zae_expected_user" ] || [ "$zae_pass" != "$zae_expected_pass" ]; then
        return 1
    fi
    return 0
}

# Отправка клиенту текстового challenge (механизм auth-pending / crtext
# из OpenVPN 2.5+). Формат auth_pending_file:
#   1-я строка — таймаут в секундах
#   2-я строка — метод (crtext)
#   3-я строка — EXTRA: CR_TEXT:<flags>:<challenge_text>
zae_send_challenge() {
    challenge_text="$1"
    timeout="${2:-60}"
    printf '%s\n%s\n%s\n' "$timeout" "crtext" "CR_TEXT:E,R:${challenge_text}" > "$auth_pending_file"
}

# Декодирование ответа клиента (файл с base64) в текст
zae_decode_response() {
    base64 -d < "$1" 2>/dev/null | tr -d '\r\n'
}

# Запись результата отложенной аутентификации (1 — принято, 0 — отклонено)
zae_auth_result() {
    printf '%s' "$1" > "$auth_control_file"
}

# Сообщение о причине отказа (показывается клиенту)
zae_fail() {
    if [ -n "${auth_failed_reason_file:-}" ]; then
        printf '%s\n' "$1" > "$auth_failed_reason_file"
    fi
    zae_log "Отказ: $1"
}
