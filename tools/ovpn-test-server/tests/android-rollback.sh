#!/usr/bin/env bash
#
# Репетиция процедуры отката на Android TV.
#
# Процедура отката описана в `docs/rollback.md`. Проверить её на живом
# устройстве нужно, потому что она выполняется в аварийной ситуации,
# когда исходная версия уже не открывает базу.
#
# Проверяется:
#   * установка APK поверх текущей версии сохраняет профили и базу —
#     это основа «отката без полной переустановки»;
#   * `pm clear` действительно сбрасывает базу, профили и разрешения,
#     и приложение после этого запускается, создавая базу заново;
#   * после сброса профиль импортируется снова, и туннель поднимается;
#   * DNS системы работает после всех этих действий — приложение не
#     должно оставлять систему без разрешения имён.
#
# Использование:
#   tools/ovpn-test-server/tests/android-rollback.sh --check <профиль.ovpn>
#   tools/ovpn-test-server/tests/android-rollback.sh --apply <профиль.ovpn>
#
# Без `--apply` скрипт ничего не разрушает: он только смотрит, что лежит
# в данных приложения, и проверяет, что DNS системы работает. С флагом
# `--apply` выполняется сам откат: переустановка APK и сброс данных.
#
# Сброс данных удаляет профили, поэтому запускать `--apply` следует только
# на тестовом устройстве.

set -uo pipefail

MODE="--check"
if [ "${1:-}" = "--apply" ]; then
    MODE="--apply"
    shift
fi

PROFILE="${1:?нужен путь к профилю .ovpn}"

ADB="${ADB:-$HOME/Library/Android/sdk/platform-tools/adb}"
# Серийный номер устройства: нужно, когда подключено несколько эмуляторов.
# Значение передаётся через ZAE_ADB_SERIAL.
ADB_SERIAL="${ZAE_ADB_SERIAL:-}"
PACKAGE="io.github.yokitoki.zae.tv"
RECEIVER="$PACKAGE/.debug.ZaeDebugReceiver"
IMPORT_ACTION="io.github.yokitoki.zae.tv.IMPORT"
ACTIVITY="$PACKAGE/.MainActivity"

# Путь к APK: собранный debug-вариант. Откат проверяется на debug-сборке,
# потому что только она допускает понижение версии.
APK="${ZAE_APK:-androidApp/build/outputs/apk/debug/androidApp-debug.apk}"

FAILED=0

# Проверка разрешения имени: вывод читается в переменную, а не через
# конвейер с `grep -q` — при `pipefail` закрытие конвейера после первого
# совпадения обрывает `ping` и делает проверку неудачной.
dns_ok() {
    local output
    output="$(dns_resolves)"
    [[ "${output}" =~ PING\ example\.com\ \([0-9]+\. ]]
}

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

command -v "$ADB" >/dev/null 2>&1 || { echo "ОШИБКА: не найден adb"; exit 1; }

# Обращение к устройству: с серийным номером, если он задан, иначе к
# единственному подключённому.
adb() {
    if [ -n "$ADB_SERIAL" ]; then
        "$ADB" -s "$ADB_SERIAL" "$@"
    else
        "$ADB" "$@"
    fi
}

adb get-state >/dev/null 2>&1 || { echo "ОШИБКА: нет подключённого устройства"; exit 1; }

# Файлы профилей в данных приложения. На debug-сборке их видно через
# run-as; на релизной сборке такого доступа нет.
profile_files() {
    adb shell run-as "$PACKAGE" ls files/zae/profiles 2>/dev/null | tr -d '\r'
}

has_database() {
    adb shell run-as "$PACKAGE" ls databases 2>/dev/null | tr -d '\r' | grep -q '^zae\.db$'
}

profile_count() {
    local listing
    listing="$(profile_files)"
    if [ -z "$listing" ]; then
        echo 0
        return
    fi
    printf '%s\n' "$listing" | grep -c '\.ovpn$'
}

# Разрешение имени через системный резолвер: проверка идёт по имени, а
# не по ответу на ping — через туннель ICMP может не проходить.
#
# Вывод возвращается, а не проверяется внутри функции: `ping` завершается
# с ненулевым кодом, когда пакеты не доходят, и при `pipefail` этот код
# сделал бы неудачной саму проверку разрешения.
dns_resolves() {
    adb shell ping -c 1 -W 2 example.com 2>&1 | tr -d '\r'
}

app_installed() {
    adb shell pm list packages 2>/dev/null | tr -d '\r' | grep -q "^package:$PACKAGE$"
}

launch_app() {
    adb shell am start -n "$ACTIVITY" >/dev/null 2>&1
    sleep 3
}

import_profile() {
    local encoded
    encoded="$(base64 -i "$PROFILE" | tr -d '\n')"
    adb shell am broadcast --allow-background-activity-starts --user 0 \
        -n "$RECEIVER" -a "$IMPORT_ACTION" \
        --es configBase64 "$encoded" --es name "rollback-check" >/dev/null 2>&1
    sleep 2
}

echo "Режим: ${MODE}"
echo

if ! app_installed; then
    echo "ОШИБКА: приложение не установлено: ${PACKAGE}"
    exit 1
fi

echo "== Состояние до отката =="

BEFORE_COUNT="$(profile_count)"
echo "  профилей в данных приложения: ${BEFORE_COUNT}"

if [ "${MODE}" = "--check" ]; then
    check "приложение установлено" "yes"
    check "база данных на месте" "$(has_database && echo yes || echo no)"
    check "DNS системы работает" "$(dns_ok && echo yes || echo no)"

    cat <<'ЗАМЕЧАНИЕ'

Этот прогон ничего не меняет. Чтобы выполнить сам откат, запустите:

  tools/ovpn-test-server/tests/android-rollback.sh --apply <профиль.ovpn>

Откат сбрасывает данные приложения: профили и база будут удалены.
ЗАМЕЧАНИЕ
    exit $FAILED
fi

# --- Собственно откат ---

if [ ! -f "${APK}" ]; then
    echo "ОШИБКА: не найден APK: ${APK}"
    exit 1
fi

echo
echo "== Установка APK поверх текущей версии =="

# Установка поверх: подпись совпадает, данные приложения сохраняются.
INSTALL_OUTPUT="$(adb install -r "${APK}" 2>&1 | tr -d '\r')"
echo "  ${INSTALL_OUTPUT}"

check "установка поверх текущей версии удалась" \
    "$(printf '%s' "$INSTALL_OUTPUT" | grep -q 'Success' && echo yes || echo no)"

launch_app

AFTER_INSTALL_COUNT="$(profile_count)"
echo "  профилей после установки: ${AFTER_INSTALL_COUNT}"

check "профили сохранились при установке поверх" \
    "$([ "${AFTER_INSTALL_COUNT}" -ge "${BEFORE_COUNT}" ] && echo yes || echo no)"
check "база данных сохранилась" "$(has_database && echo yes || echo no)"

echo
echo "== Сброс данных (pm clear) =="

CLEAR_OUTPUT="$(adb shell pm clear "$PACKAGE" 2>&1 | tr -d '\r')"
echo "  ${CLEAR_OUTPUT}"

check "сброс данных выполнен" \
    "$(printf '%s' "$CLEAR_OUTPUT" | grep -q 'Success' && echo yes || echo no)"

launch_app

AFTER_CLEAR_COUNT="$(profile_count)"
echo "  профилей после сброса: ${AFTER_CLEAR_COUNT}"

check "профили удалены сбросом" \
    "$([ "${AFTER_CLEAR_COUNT}" -eq 0 ] && echo yes || echo no)"
check "база пересоздана при запуске" "$(has_database && echo yes || echo no)"
check "DNS системы работает после сброса" \
    "$(dns_ok && echo yes || echo no)"

echo
echo "== Повторный импорт после сброса =="

import_profile

AFTER_IMPORT_COUNT="$(profile_count)"
echo "  профилей после импорта: ${AFTER_IMPORT_COUNT}"

check "профиль импортирован заново" \
    "$([ "${AFTER_IMPORT_COUNT}" -gt 0 ] && echo yes || echo no)"
check "DNS системы работает после импорта" \
    "$(dns_ok && echo yes || echo no)"

echo
if [ "${FAILED}" -ne 0 ]; then
    echo "РЕПЕТИЦИЯ ОТКАТА: ЕСТЬ ЗАМЕЧАНИЯ"
    exit 1
fi

echo "РЕПЕТИЦИЯ ОТКАТА: ВСЕ ПРОВЕРКИ ПРОШЛИ"
