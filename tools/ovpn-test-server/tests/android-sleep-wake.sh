#!/usr/bin/env bash
#
# Проверка сценария «сон и пробуждение» на Android TV.
#
# Сценарий 5 из `docs/emergency-scenarios.md`. Проверяется то, что нельзя
# увидеть в коде: туннель и DNS системы должны пережить уход экрана в сон
# и восстановиться после пробуждения.
#
# На эмуляторе полностью воспроизводится не сон устройства, а выключение
# экрана: система переводит устройство в состояние `Asleep`, приложение
# уходит в фон, а foreground-сервис VPN продолжает работать. Именно эта
# часть сценария и находится под контролем ZAE, поэтому она и проверяется.
# Проверка настоящего сна устройства описана в `docs/emergency-scenarios.md`
# и требует физического устройства.
#
# Использование:
#   tools/ovpn-test-server/tests/android-sleep-wake.sh <профиль.ovpn>
#
# Профиль должен указывать на адрес, доступный с эмулятора (10.0.2.2 — хост
# с точки зрения эмулятора). Если профиль не задан, проверяется уже
# поднятый туннель — так сценарий можно прогнать на работающем прогоне,
# не прерывая его.
#
# Профиль, если он задан, поднимается на этом же устройстве: Android
# допускает только один системный VPN, поэтому прогон прервёт тот туннель,
# который уже поднят.

set -uo pipefail

PROFILE="${1:-}"

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
PACKAGE="io.github.yokitoki.zae.tv"
RECEIVER="$PACKAGE/.debug.ZaeDebugReceiver"
CONNECT="io.github.yokitoki.zae.tv.CONNECT"

# Время, которое туннель проводит без экрана.
SLEEP_SECONDS="${ZAE_SLEEP_SECONDS:-30}"

command -v "$ADB" >/dev/null 2>&1 || { echo "ОШИБКА: не найден adb"; exit 1; }
"$ADB" get-state >/dev/null 2>&1 || { echo "ОШИБКА: нет подключённого устройства"; exit 1; }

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

# Состояние питания устройства: Awake или Asleep.
wakefulness() {
    "$ADB" shell dumpsys power 2>/dev/null | tr -d '\r' \
        | grep -oE 'mWakefulness=[A-Za-z]+' | head -n 1 | cut -d= -f2
}

# Имя тун-интерфейса, в котором есть маршрут по умолчанию.
#
# Имя туннеля не фиксируется: после переподключения система Android выдаёт
# туннелю следующий свободный номер (tun1, tun2 и так далее).
tunnel_interface() {
    "$ADB" shell "ip route show table all" 2>/dev/null \
        | tr -d '\r' \
        | grep -oE 'default dev tun[0-9]+' \
        | head -n 1 \
        | awk '{print $3}'
}

# Отвечает ли DNS через туннель: имя разрешается в адрес.
#
# Проверяется именно разрешение имени, а не ответ на эхо-запрос: через
# туннель ICMP не проходит, поэтому `ping` возвращает потери, но имя при
# этом разрешается — в строке начала вывода печатается найденный адрес.
#
# Конвейера здесь нет намеренно: `ping` завершается с ненулевым кодом при
# потерях, и при `pipefail` успешный поиск по выводу не изменил бы итоговый
# код функции.
dns_resolves() {
    local output
    output="$("$ADB" shell "ping -c 1 -W 5 example.com" 2>/dev/null)"
    [[ "$output" =~ PING\ example\.com\ \([0-9]+\. ]]
}

# Работает ли VPN-сервис как foreground-сервис.
service_is_foreground() {
    "$ADB" shell dumpsys activity services "$PACKAGE" 2>/dev/null \
        | grep -q "isForeground=true"
}

if [ -n "$PROFILE" ]; then
    if [ ! -f "$PROFILE" ]; then
        echo "ОШИБКА: не найден профиль: $PROFILE"
        exit 1
    fi

    echo "Сброс журнала"
    "$ADB" logcat -c

    echo "Подключение"
    CONFIG_BASE64="$(base64 -i "$PROFILE" | tr -d '\n')"
    broadcast "$CONNECT" --es configBase64 "$CONFIG_BASE64" --es user zae --es pass zae-test
    if wait_for_log "ZaeVpn.*Состояние: Подключено" 45; then
        check "соединение установлено" yes
    else
        check "соединение установлено" no
        echo "ОШИБКА: без соединения сценарий не проверяется"
        exit 1
    fi
else
    echo "Используется уже поднятый туннель"
fi

INTERFACE="$(tunnel_interface)"
if [ -n "$INTERFACE" ]; then
    check "тун-интерфейс поднят (${INTERFACE})" yes
else
    check "тун-интерфейс поднят" no
    echo "ОШИБКА: без туннеля сценарий не проверяется"
    exit 1
fi

echo "Гашение экрана"
"$ADB" shell input keyevent 26 >/dev/null 2>&1
sleep 3
if [ "$(wakefulness)" = "Asleep" ]; then
    check "устройство перешло в сон" yes
else
    check "устройство перешло в сон" no
fi

echo "Проверки во сне (${SLEEP_SECONDS} с)"
sleep "$SLEEP_SECONDS"

if service_is_foreground; then
    check "foreground-сервис VPN работает во сне" yes
else
    check "foreground-сервис VPN работает во сне" no
fi

if [ -n "$(tunnel_interface)" ]; then
    check "тун-интерфейс уцелел во сне" yes
else
    check "тун-интерфейс уцелел во сне" no
fi

if dns_resolves; then
    check "DNS системы работает во сне" yes
else
    check "DNS системы работает во сне" no
fi

if "$ADB" logcat -d 2>/dev/null | grep -q "ZaeVpn.*Состояние: Подключено"; then
    check "состояние сессии — подключено" yes
else
    check "состояние сессии — подключено" no
fi

echo "Пробуждение"
"$ADB" shell input keyevent 224 >/dev/null 2>&1
sleep 3
if [ "$(wakefulness)" = "Awake" ]; then
    check "устройство проснулось" yes
else
    check "устройство проснулось" no
fi

echo "Проверки после пробуждения"
sleep 5

RECOVERED="$(tunnel_interface)"
if [ -n "$RECOVERED" ]; then
    check "тун-интерфейс поднят после пробуждения (${RECOVERED})" yes
else
    check "тун-интерфейс поднят после пробуждения" no
fi

if dns_resolves; then
    check "DNS системы работает после пробуждения" yes
else
    check "DNS системы работает после пробуждения" no
fi

if "$ADB" logcat -d 2>/dev/null | grep -q "ZaeVpn.*Состояние: Подключено"; then
    check "соединение восстановлено после пробуждения" yes
else
    check "соединение восстановлено после пробуждения" no
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "ВСЕ ПРОВЕРКИ ПРОШЛИ"
    exit 0
fi
echo "ЕСТЬ НЕПРОЙДЕННЫЕ ПРОВЕРКИ"
exit 1
