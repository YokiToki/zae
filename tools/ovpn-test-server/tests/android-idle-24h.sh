#!/usr/bin/env bash
#
# Idle-прогон туннеля: контроль стабильности соединения и потребления
# ресурсов в течение заданного времени (по умолчанию 24 часа).
#
# Туннель поднимается один раз и не переподключается вручную: проверяется,
# что соединение самостоятельно переживает длительный простой, а счётчики
# ядра продолжают обновляться.
#
# Если соединение всё-таки разрывается, приложение поднимает интерфейс-
# заглушку и переподключается само. Такой переход не считается отказом:
# туннель остаётся доступным, а сам факт переподключения попадает в отчёт.
# Отказом считается ситуация, когда туннель недоступен на момент проверки.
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

# Интерфейс туннеля: имя интерфейса, в котором есть маршрут по умолчанию.
#
# Имя интерфейса не фиксируется: после переподключения система Android
# выдаёт туннелю следующий свободный номер (tun1, tun2 и так далее).
# Проверка по имени tun0 в таких случаях даёт ложный отказ.
tunnel_interface() {
    "$ADB" shell "ip route show table all" 2>/dev/null \
        | tr -d '\r' \
        | grep -oE 'default dev tun[0-9]+' \
        | head -n 1 \
        | awk '{print $3}'
}

# Доступно ли устройство.
#
# Эмулятор может быть остановлен из-за нехватки памяти на машине: это не
# отказ туннеля, и ждать надо не туннель, а возврата устройства.
device_alive() {
    "$ADB" shell true >/dev/null 2>&1
}

# Ждёт до заданного момента по настенным часам.
#
# `sleep` считает время по монотонным часам, которые на macOS останавливаются
# во системного сна. Если машина уснула, `sleep 300` растянется на часы, и
# прогон замрёт, хотя туннель всё это время не работал. Поэтому ожидание
# считается по настенным часам: после пробуждения цикл сразу продолжает
# отсчёт с текущего момента.
wait_until() {
    local target="$1"
    while [ "$(date +%s)" -lt "$target" ]; do
        local remaining=$(( target - $(date +%s) ))
        if [ "$remaining" -gt 15 ]; then
            sleep 15
        else
            sleep 1
        fi
    done
}

# Ждёт возврата устройства, но не дольше заданного времени.
#
# Возвращает 0, если устройство снова доступно.
wait_for_device() {
    local limit="${1:-900}"
    local deadline=$(( $(date +%s) + limit ))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        if device_alive; then
            return 0
        fi
        echo "Устройство недоступно, ожидание возврата (до $(date -r "$deadline" '+%H:%M:%S'))"
        wait_until $(( $(date +%s) + 30 ))
    done
    return 1
}

echo "=== Idle-прогон: ${MINUTES} минут, интервал проверки ${INTERVAL} с ==="
echo "Начало: $(date '+%Y-%m-%d %H:%M:%S')"

# Машина не должна засыпать.
#
# Сон хоста останавливает и эмулятор, и туннель, а вместе с ним
# останавливается счётчик времени в самом прогоне: интервал ожидания
# растягивается на часы, а туннель успевает несколько раз отвалиться по
# не связанной с ним причине. Результат такого прогона ничего не
# говорит о приложении.
#
# `caffeinate -s` запрещает системный сон только при питании от сети, а
# ноутбук в этой среде работает от батареи: без розетки сон закрытой
# крышкой всё равно происходит. Поэтому прогон измеряет и такие остановки
# и не считает их временем работы туннеля.
if command -v caffeinate >/dev/null 2>&1; then
    caffeinate -dimsu -w $$ &
    CAFFEINATE_PID=$!
    trap 'kill "$CAFFEINATE_PID" 2>/dev/null || true' EXIT
    echo "Простой машины заблокирован (caffeinate)"
else
    echo "ВНИМАНИЕ: caffeinate не найден — во время прогона машина может уснуть"
fi

broadcast "$ACTION" --es configBase64 "$CONFIG_BASE64" --es user zae --es pass zae-test
sleep 15

INTERFACE="$(tunnel_interface)"
if [ -z "$INTERFACE" ]; then
    echo "ОШИБКА: туннель не поднялся (нет маршрута по умолчанию через tun-интерфейс)"
    exit 1
fi
echo "Туннель поднят, маршрут по умолчанию через ${INTERFACE} присутствует"

DEADLINE=$(( $(date +%s) + MINUTES * 60 ))
SAMPLE=0
FAILED=0
RECONNECTS=0
DEVICE_LOSSES=0
SUSPENDS=0
PREV_COUNTERS=""
LAST_SAMPLE_AT=$(date +%s)

while [ "$(date +%s)" -lt "$DEADLINE" ]; do
    wait_until $(( $(date +%s) + INTERVAL ))

    if ! device_alive; then
        # Устройство пропало: это не отказ туннеля. Ждём возврата эмулятора
        # и продолжаем прогон, если он вернулся.
        DEVICE_LOSSES=$(( DEVICE_LOSSES + 1 ))
        echo "Устройство недоступно (возможно, эмулятор остановлен)"
        if ! wait_for_device "${ZAE_IDLE_DEVICE_WAIT:-900}"; then
            echo "ОШИБКА: устройство не вернулось"
            FAILED=1
            break
        fi
        echo "Устройство вернулось"
        PREV_COUNTERS=""
        continue
    fi

    # Пауза длиннее интервала означает, что машина засыпала: во сне
    # эмулятор и туннель не работают, и такой отрезок ничего не говорит
    # о приложении. Простой не входит в замер: срок прогона продлевается
    # на время остановки, иначе 24 часа наберутся меньше чем за сутки.
    NOW_AT=$(date +%s)
    ELAPSED_S=$(( NOW_AT - LAST_SAMPLE_AT ))
    if [ "$ELAPSED_S" -gt $(( INTERVAL * 2 )) ]; then
        SUSPENDS=$(( SUSPENDS + 1 ))
        IDLE_S=$(( ELAPSED_S - INTERVAL ))
        DEADLINE=$(( DEADLINE + IDLE_S ))
        echo "ВНИМАНИЕ: машина была неактивна ${ELAPSED_S} с (сон или остановка эмулятора), срок прогона продлён на ${IDLE_S} с"
    fi
    LAST_SAMPLE_AT="$NOW_AT"

    CURRENT_INTERFACE="$(tunnel_interface)"
    if [ -z "$CURRENT_INTERFACE" ]; then
        echo "ОШИБКА: туннель недоступен (нет маршрута по умолчанию через tun-интерфейс)"
        FAILED=1
        break
    fi
    if [ "$CURRENT_INTERFACE" != "$INTERFACE" ]; then
        # Туннель переподключился: система выдала новый интерфейс. Само
        # переподключение — штатное поведение, отказом не считается.
        RECONNECTS=$(( RECONNECTS + 1 ))
        echo "Переподключение: интерфейс сменился ${INTERFACE} → ${CURRENT_INTERFACE}"
        INTERFACE="$CURRENT_INTERFACE"
    fi

    COUNTERS="$(counters)"
    if [ -z "$COUNTERS" ]; then
        echo "ОШИБКА: журнал сервиса не обновляется"
        FAILED=1
        break
    fi

    IN_BYTES="$(echo "$COUNTERS" | sed -n 's/.*в=\([0-9]*\).*/\1/p')"
    PREV_IN_BYTES="$(echo "$PREV_COUNTERS" | sed -n 's/.*в=\([0-9]*\).*/\1/p')"
    if [ -n "$PREV_IN_BYTES" ] && [ -n "$IN_BYTES" ] && [ "$IN_BYTES" -lt "$PREV_IN_BYTES" ]; then
        # Счётчики обнулились: сессия пересоздана.
        RECONNECTS=$(( RECONNECTS + 1 ))
        echo "Переподключение: счётчики сброшены (${PREV_COUNTERS} → ${COUNTERS})"
    elif [ -n "$PREV_COUNTERS" ] && [ "$COUNTERS" = "$PREV_COUNTERS" ]; then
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
echo "Переподключений: ${RECONNECTS}"
echo "Потерь устройства: ${DEVICE_LOSSES}"
echo "Остановок машины: ${SUSPENDS}"
if [ "$FAILED" -eq 0 ]; then
    echo "Idle-прогон завершён: туннель оставался активным всё измеренное время"
else
    echo "Idle-прогон прерван из-за ошибки"
fi
echo "Конец: $(date '+%Y-%m-%d %H:%M:%S')"

exit "$FAILED"
