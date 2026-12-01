#!/usr/bin/env bash
#
# Стресс-проверка JNI-слоя на эмуляторе: много циклов подключения и
# отключения без роста числа открытых дескрипторов.
#
# Проверяется то, что нельзя поймать на macOS: владение дескриптором
# тун-интерфейса между ядром, JNI-слоем и VpnService. Ошибка в этом месте
# проявляется как рост числа дескрипторов или падение процесса.
#
# Использование:
#   tools/ovpn-test-server/tests/android-fd-stress.sh <профиль.ovpn> [циклов]
#
# Профиль должен указывать на адрес, доступный с эмулятора (10.0.2.2 — хост
# с точки зрения эмулятора).

set -uo pipefail

PROFILE="${1:?нужен путь к профилю .ovpn}"
CYCLES="${2:-100}"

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

# Число открытых дескрипторов процесса приложения.
#
# Список дескрипторов виден только владельцу процесса, поэтому команда
# выполняется через run-as от имени приложения.
fd_count() {
    local pid
    pid="$("$ADB" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' | awk '{print $1}')"
    if [ -z "$pid" ]; then
        echo "-1"
        return
    fi
    "$ADB" shell "run-as $PACKAGE ls /proc/$pid/fd 2>/dev/null | wc -l" | tr -d '\r'
}

echo "Сброс журнала"
"$ADB" logcat -c

echo "Первый цикл: измерение состояния"
broadcast "$ACTION" --es configBase64 "$CONFIG_BASE64" --es user zae --es pass zae-test
sleep 6
FD_BEFORE="$(fd_count)"
echo "Дескрипторов до циклов: $FD_BEFORE"

FAILED=0
for cycle in $(seq 1 "$CYCLES"); do
    broadcast "$ACTION" --es configBase64 "$CONFIG_BASE64" --es user zae --es pass zae-test
    sleep 2
    broadcast "$DISCONNECT"
    sleep 1

    if [ $((cycle % 10)) -eq 0 ]; then
        alive="$(fd_count)"
        if [ "$alive" = "-1" ]; then
            echo "цикл $cycle: процесс приложения не найден"
            FAILED=1
            break
        fi
        echo "цикл $cycle: дескрипторов $alive"
    fi
done

FD_AFTER="$(fd_count)"
echo "Дескрипторов после циклов: $FD_AFTER"

# Допустимый рост — не больше пяти дескрипторов: соединение закрывает
# сокеты и дескриптор тун-интерфейса, но несколько служебных дескрипторов
# остаются в процессе.
if [ "$FD_AFTER" = "-1" ] || [ $((FD_AFTER - FD_BEFORE)) -gt 5 ]; then
    echo "Число дескрипторов выросло недопустимо"
    FAILED=1
fi

echo "Проверка журнала на ошибки"
ERRORS="$("$ADB" logcat -d 2>&1 | grep -cE "FATAL EXCEPTION|Bad JNI|detached thread|SIGSEGV|double free|Aborted")"
echo "Ошибок в журнале: $ERRORS"

if [ "$ERRORS" != "0" ]; then
    FAILED=1
    "$ADB" logcat -d 2>&1 | grep -E "FATAL EXCEPTION|Bad JNI|detached thread|SIGSEGV|double free|Aborted" | head -20
fi

if [ "$FAILED" = "0" ]; then
    echo "Все проверки пройдены"
    exit 0
fi
echo "Проверки не пройдены"
exit 1
