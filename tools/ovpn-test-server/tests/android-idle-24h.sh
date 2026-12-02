#!/usr/bin/env bash
#
# Idle-прогон туннеля: контроль стабильности соединения и потребления
# ресурсов в течение заданного времени (по умолчанию 24 часа).
#
# Туннель поднимается один раз и не переподключается: проверяется, что
# соединение самостоятельно переживает длительный простой, а счётчики
# ядра продолжают обновляться.
#
# Использование:
#   tools/ovpn-test-server/tests/android-idle-24h.sh <профиль.ovpn> [минуты]
#
# Профиль должен указывать на адрес, доступный с эмулятора (10.0.2.2 — хост
# с точки зрения эмулятора) и содержать redirect-gateway def1.

set -uo pipefail

PROFILE="${1:?нужен путь к профилю .ovpn}"
MINUTES="${2:-1440}"
INTERVAL="${ZAE_IDLE_INTERVAL:-300}"

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
PACKAGE="io.github.yokitoki.zae.tv"
RECEIVER="$PACKAGE/.debug.ZaeDebugReceiver"
ACTION="io.github.yokitoki.zae.tv.CONNECT"
DISCONNECT="io.github.yokitoki.zae.tv.DISCONNECT"

command -v "$ADB" >/dev/null 2>&1 || { echo "ОШИБКА: не найден adb"; exit 1; }
"$ADB" get-state >/dev/null 2>&1 || { echo "ОШИБКА: нет подключённого устройства"; exit 1; }

CONFIG_BASE64="$(base64 -i "$PROFILE" | tr -d '\n')"

broadcast() {
    "$ADB" shell am broadcast --allow-background-activity-starts --user 0 \
        -n "$RECEIVER" -a "$1" "${@:2}" >/dev/null 2>&1
}

# Счётчик пакетов из журнала сервиса: пара «в=<n> out=<n>».
counters() {
    "$ADB" logcat -d 2>/dev/null \
        | grep -o "в=[0-9]* out=[0-9]*" \
        | tail -n 1 \
        | tr -d '\r'
}

fd_count() {
    local pid
    pid="$("$ADB" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' | awk '{print $1}')"
    if [ -z "$pid" ]; then
        echo "-1"
        return
    fi
    "$ADB" shell "run-as $PACKAGE ls /proc/$pid/fd 2>/dev/null | wc -l" | tr -d '\r'
}

echo "=== Idle-прогон: ${MINUTES} минут, интервал проверки ${INTERVAL} с ==="
echo "Начало: $(date '+%Y-%m-%d %H:%M:%S')"

broadcast "$ACTION" --es configBase64 "$CONFIG_BASE64" --es user zae --es pass zae-test
sleep 15

if ! "$ADB" shell "ip route show table all" 2>/dev/null | grep -q "default dev tun0"; then
    echo "ОШИБКА: туннель не поднялся (нет маршрута по умолчанию через tun0)"
    exit 1
fi
echo "Туннель поднят, маршрут по умолчанию через tun0 присутствует"

DEADLINE=$(( $(date +%s) + MINUTES * 60 ))
SAMPLE=0
FAILED=0
PREV_COUNTERS=""

while [ "$(date +%s)" -lt "$DEADLINE" ]; do
    sleep "$INTERVAL"

    if ! "$ADB" shell "ip route show table all" 2>/dev/null | grep -q "default dev tun0"; then
        echo "ОШИБКА: маршрут по умолчанию через tun0 пропал"
        FAILED=1
        break
    fi

    COUNTERS="$(counters)"
    if [ -z "$COUNTERS" ]; then
        echo "ОШИБКА: журнал сервиса не обновляется"
        FAILED=1
        break
    fi
    if [ -n "$PREV_COUNTERS" ] && [ "$COUNTERS" = "$PREV_COUNTERS" ]; then
        echo "ОШИБКА: счётчики не изменились за интервал ($COUNTERS)"
        FAILED=1
        break
    fi
    PREV_COUNTERS="$COUNTERS"

    SAMPLE=$(( SAMPLE + 1 ))
    FD="$(fd_count)"
    echo "отсчёт ${SAMPLE}: $COUNTERS, дескрипторов ${FD}, $(date '+%H:%M:%S')"

    if [ "$FD" = "-1" ]; then
        echo "ОШИБКА: процесс приложения не найден"
        FAILED=1
        break
    fi
done

echo "--- итог ---"
echo "Отсчётов: ${SAMPLE}"
if [ "$FAILED" -eq 0 ]; then
    echo "Idle-прогон завершён без разрывов: туннель оставался активным всё время"
else
    echo "Idle-прогон прерван из-за ошибки"
fi
echo "Конец: $(date '+%Y-%m-%d %H:%M:%S')"

exit "$FAILED"
