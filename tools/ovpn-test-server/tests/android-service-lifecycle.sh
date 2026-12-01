#!/usr/bin/env bash
#
# Проверка жизненного цикла VPN-сервиса на эмуляторе Android.
#
# Проверяется то, что нельзя увидеть в коде:
#   * сервис работает как foreground-сервис: уведомление есть, соединение
#     не зависит от экрана приложения;
#   * при отзыве разрешения VPN сессия останавливается, тун-интерфейс
#     снимается, а трафик не остаётся заблокированным;
#   * интерфейс-заглушка kill switch действительно блокирует трафик.
#
# Использование:
#   tools/ovpn-test-server/tests/android-service-lifecycle.sh <профиль.ovpn>
#
# Профиль должен указывать на адрес, доступный с эмулятора (10.0.2.2 — хост
# с точки зрения эмулятора).

set -uo pipefail

PROFILE="${1:?нужен путь к профилю .ovpn}"

# Вариант тестового сервера, если он запускается этим репозиторием.
# Пусто — сервер считается внешним, и его нельзя останавливать.
VARIANT="${ZAE_TEST_VARIANT:-}"

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
PACKAGE="io.github.yokitoki.zae.tv"
RECEIVER="$PACKAGE/.debug.ZaeDebugReceiver"
CONNECT="io.github.yokitoki.zae.tv.CONNECT"
DISCONNECT="io.github.yokitoki.zae.tv.DISCONNECT"
REVOKE="io.github.yokitoki.zae.tv.REVOKE"

command -v "$ADB" >/dev/null 2>&1 || { echo "ОШИБКА: не найден adb"; exit 1; }
"$ADB" get-state >/dev/null 2>&1 || { echo "ОШИБКА: нет подключённого устройства"; exit 1; }

CONFIG_BASE64="$(base64 -i "$PROFILE" | tr -d '\n')"
FAILED=0

check() {
    local name="$1"
    local ok="$2"
    if [ "$ok" = "yes" ]; then
        echo "  ok   $name"
    else
        echo "  FAIL $name"
        FAILED=1
    fi
}

broadcast() {
    "$ADB" shell am broadcast --allow-background-activity-starts --user 0 \
        -n "$RECEIVER" -a "$1" "${@:2}" >/dev/null 2>&1
}

# Ждёт появления строки в журнале приложения.
wait_for_log() {
    local pattern="$1"
    local timeout="${2:-30}"
    local waited=0
    while [ "$waited" -lt "$timeout" ]; do
        if "$ADB" logcat -d 2>/dev/null | grep -qE "$pattern"; then
            return 0
        fi
        sleep 1
        waited=$((waited + 1))
    done
    return 1
}

vpn_interface() {
    "$ADB" shell "ip addr show tun0 2>/dev/null | head -1" 2>/dev/null | tr -d '\r'
}

echo "Сброс журнала"
"$ADB" logcat -c

echo "Подключение"
broadcast "$CONNECT" --es configBase64 "$CONFIG_BASE64" --es user zae --es pass zae-test
if wait_for_log "ZaeVpn.*Состояние: Подключено" 45; then
    check "соединение установлено" yes
else
    check "соединение установлено" no
fi

echo "Foreground-уведомление"
NOTIFICATION="$("$ADB" shell dumpsys notification 2>/dev/null | grep -c "io.github.yokitoki.zae.tv" || true)"
if [ "${NOTIFICATION:-0}" -gt 0 ]; then
    check "уведомление сервиса присутствует" yes
else
    check "уведомление сервиса присутствует" no
fi

echo "Тун-интерфейс"
INTERFACE="$(vpn_interface)"
if echo "$INTERFACE" | grep -q "tun0"; then
    check "тун-интерфейс поднят" yes
else
    check "тун-интерфейс поднят" no
fi

echo "Смена сети"
"$ADB" shell svc wifi disable >/dev/null 2>&1
sleep 8
"$ADB" shell svc wifi enable >/dev/null 2>&1
sleep 15
if wait_for_log "ZaeNetwork.*Сеть (изменилась|потеряна)" 30; then
    check "смена сети замечена наблюдателем" yes
else
    check "смена сети замечена наблюдателем" no
fi
if "$ADB" logcat -d 2>/dev/null | grep -q "ZaeVpn.*Состояние: Подключено"; then
    check "соединение восстановилось после смены сети" yes
else
    check "соединение восстановилось после смены сети" no
fi

echo "Kill switch при обрыве соединения"
if [ -n "${VARIANT}" ]; then
    SERVER_SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/run-server.sh"
    "${SERVER_SCRIPT}" --stop --variant "${VARIANT}" >/dev/null 2>&1

    # Сторожевой таймер замечает умерший туннель по исходящему трафику без
    # ответа: ядро в пользовательском режиме простоями не следит.
    if wait_for_log "ZaeVpn.*Интерфейс-заглушка поднят" 120; then
        check "поднят интерфейс-заглушка вместо туннеля" yes
    else
        check "поднят интерфейс-заглушка вместо туннеля" no
    fi

    if "$ADB" shell "ping -c 2 -W 2 10.0.2.2" 2>/dev/null | grep -q "bytes from"; then
        check "трафик наружу не проходит" no
    else
        check "трафик наружу не проходит" yes
    fi

    "${SERVER_SCRIPT}" --variant "${VARIANT}" >/dev/null 2>&1
    if wait_for_log "ZaeVpn.*Состояние: Подключено" 90; then
        check "соединение восстановилось после возврата сервера" yes
    else
        check "соединение восстановилось после возврата сервера" no
    fi
else
    echo "  пропуск: вариант сервера не задан (ZAE_TEST_VARIANT)"
fi

echo "Отзыв разрешения VPN"
broadcast "$REVOKE"
sleep 3
if wait_for_log "ZaeVpn.*Разрешение VPN отозвано" 10; then
    check "отзыв обработан сервисом" yes
else
    check "отзыв обработан сервисом" no
fi

INTERFACE="$(vpn_interface)"
if echo "$INTERFACE" | grep -q "tun0"; then
    check "тун-интерфейс снят после отзыва" no
else
    check "тун-интерфейс снят после отзыва" yes
fi

echo "Трафик после отзыва"
if "$ADB" shell "ping -c 2 -W 2 10.0.2.2" 2>/dev/null | grep -q "bytes from"; then
    check "трафик не остался заблокированным" yes
else
    check "трафик не остался заблокированным" no
fi

echo "Проверка журнала на ошибки"
ERRORS="$("$ADB" logcat -d 2>/dev/null | grep -cE "FATAL EXCEPTION|AndroidRuntime.*E |Bad JNI|detached thread|SIGSEGV" || true)"
if [ "${ERRORS:-0}" -eq 0 ]; then
    check "в журнале нет ошибок" yes
else
    check "в журнале нет ошибок" no
fi

if [ "$FAILED" -eq 0 ]; then
    echo "Все проверки пройдены"
    exit 0
fi
echo "ПРОВАЛЕНО проверок"
exit 1
