#!/usr/bin/env bash
#
# Сквозной сценарий M2 на macOS.
#
# Проверяет цепочку целиком: установка привилегированного помощника,
# подключение через защищённый IPC, состояние сессии и трафик, аварийное
# завершение помощника и восстановление сетевого состояния.
#
# Сценарию нужны права root: он устанавливает и удаляет помощника, а
# DNS и маршруты меняет только root. Поэтому скрипт сам вызывает sudo —
# достаточно один раз ответить на запрос пароля.
#
# Запуск:
#   sudo native/scripts/e2e-macos.sh [профиль.ovpn]
#
# Профиль по умолчанию — клиентский профиль тестового сервера
# (tools/ovpn-test-server/profiles/client-userpass.ovpn). Тестовый сервер
# должен быть запущен: tools/ovpn-test-server/run-server.sh --variant userpass

set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
NATIVE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
REPO_DIR="$(cd "${NATIVE_DIR}/.." && pwd)"
TEST_SERVER_DIR="${REPO_DIR}/tools/ovpn-test-server"

PROFILE="${1:-${TEST_SERVER_DIR}/profiles/client-userpass.ovpn}"
USERNAME="${ZAE_TEST_USER:-zae}"
PASSWORD="${ZAE_TEST_PASS:-zae-test}"

HELPER_BIN="${NATIVE_DIR}/build/macos-arm64/helper/zae-helper"
# Установленный помощник — другой файл: процесс запускается из
# /Library/PrivilegedHelperTools, и искать его нужно именно там.
INSTALLED_HELPER="/Library/PrivilegedHelperTools/zae-helper"
SOCKET="/var/run/zae/helper.sock"

PASSED=0
FAILED=0

# Снимок сетевого состояния: его сравнивают до и после аварии.
DNS_SNAPSHOT=""
ROUTE_SNAPSHOT=""

log() {
    printf '%s\n' "$*"
}

section() {
    printf '\n=== %s\n' "$*"
}

check() {
    local name="$1"
    local result="$2"
    if [ "${result}" = "yes" ]; then
        printf '  ok   %s\n' "${name}"
        PASSED=$((PASSED + 1))
    else
        printf '  FAIL %s\n' "${name}"
        FAILED=$((FAILED + 1))
    fi
}

# Читает одно поле состояния сессии через IPC.
ipc_field() {
    local session_id="$1"
    local field="$2"
    sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc state "${session_id}" \
        --socket "${SOCKET}" 2>/dev/null | grep -m1 "^${field}=" | cut -d= -f2
}

snapshot_network() {
    DNS_SNAPSHOT="$(scutil --dns 2>/dev/null)"
    ROUTE_SNAPSHOT="$(netstat -rn -f inet 2>/dev/null)"
}

# Проверяет, что DNS вернулся к исходному состоянию.
#
# Сравнение идёт по содержимому resolver-конфигурации: после аварии
# помощника в системе не должно остаться ни серверов DNS туннеля, ни
# служебных зон, которые он добавлял.
dns_restored() {
    local current
    current="$(scutil --dns 2>/dev/null)"
    if [ -z "${DNS_SNAPSHOT}" ]; then
        return 1
    fi
    [ "${current}" = "${DNS_SNAPSHOT}" ]
}

require_root() {
    if [ "$(id -u)" -ne 0 ]; then
        log "Сценарию нужны права root. Запустите так:"
        log "  sudo ${SCRIPT_DIR}/e2e-macos.sh"
        exit 1
    fi
}

require_build() {
    if [ ! -x "${HELPER_BIN}" ]; then
        log "Помощник не собран. Соберите его:"
        log "  cd ${NATIVE_DIR} && cmake --build --preset macos-arm64"
        exit 1
    fi
}

section "Подготовка"
require_root
require_build

if [ ! -f "${PROFILE}" ]; then
    log "Профиль не найден: ${PROFILE}"
    exit 1
fi
log "Профиль: ${PROFILE}"

# Убираем возможные следы прошлого запуска: иначе снимок DNS будет
# сделан поверх изменённого состояния и сравнение ничего не скажет.
"${SCRIPT_DIR}/install-helper.sh" --uninstall --yes >/dev/null 2>&1 || true
"${HELPER_BIN}" --restore-dns >/dev/null 2>&1 || true
sleep 2

snapshot_network
log "Снимок сетевого состояния сделан"

section "Установка помощника"
if "${SCRIPT_DIR}/install-helper.sh" --yes >/tmp/zae-e2e-install.log 2>&1; then
    check "помощник установлен" yes
else
    check "помощник установлен" no
    tail -20 /tmp/zae-e2e-install.log
    exit 1
fi

# Ждём появления сокета: служба поднимается через launchd.
SOCKET_READY=no
for _ in $(seq 1 30); do
    if [ -S "${SOCKET}" ]; then
        SOCKET_READY=yes
        break
    fi
    sleep 1
done
check "сокет помощника появился" "${SOCKET_READY}"

section "Защищённый IPC"
# Подключение из-под обычного пользователя: сокет доступен только ему.
if sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc ping --socket "${SOCKET}" \
        >/tmp/zae-e2e-ping.log 2>&1; then
    check "помощник отвечает по IPC" yes
else
    check "помощник отвечает по IPC" no
    cat /tmp/zae-e2e-ping.log
fi

if sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc list --socket "${SOCKET}" \
        | grep -q "^sessions=0"; then
    check "список сессий пуст до подключения" yes
else
    check "список сессий пуст до подключения" no
fi

section "Подключение через IPC"
CONNECT_LOG=/tmp/zae-e2e-connect.log
if sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc connect "${PROFILE}" \
        --user "${USERNAME}" --pass "${PASSWORD}" --socket "${SOCKET}" \
        >"${CONNECT_LOG}" 2>&1; then
    check "запрос на подключение принят" yes
else
    check "запрос на подключение принят" no
    cat "${CONNECT_LOG}"
fi

SESSION_ID="$(grep -m1 '^session=' "${CONNECT_LOG}" 2>/dev/null | cut -d= -f2)"
if [ -n "${SESSION_ID}" ]; then
    check "сессия получила идентификатор" yes
else
    check "сессия получила идентификатор" no
fi

# Сессия поднимается асинхронно: ждём состояние «подключено».
CONNECTED=no
for _ in $(seq 1 30); do
    STATE="$(sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc state "${SESSION_ID}" \
        --socket "${SOCKET}" 2>/dev/null | grep -m1 '^state=' | cut -d= -f2)"
    if [ "${STATE}" = "подключено" ]; then
        CONNECTED=yes
        break
    fi
    sleep 1
done
check "сессия перешла в состояние «подключено»" "${CONNECTED}"

section "Трафик через туннель"
# Профиль может быть как split-, так и full-tunnel. Проверять надо то,
# что реально заявлено профилем: маршрут по умолчанию меняется только при
# redirect-gateway.
if grep -qE "^[[:space:]]*redirect-gateway" "${PROFILE}"; then
    FULL_TUNNEL=yes
else
    FULL_TUNNEL=no
fi
log "Профиль: $([ "${FULL_TUNNEL}" = yes ] && echo full-tunnel || echo split-tunnel)"

# Сеть туннеля: маршрут в неё ведёт через utun.
TUNNEL_ROUTE="$(netstat -rn -f inet 2>/dev/null | grep -E 'utun' | head -1)"
if [ -n "${TUNNEL_ROUTE}" ]; then
    log "Маршрут туннеля: ${TUNNEL_ROUTE}"
    check "маршрут в сеть туннеля ведёт через utun" yes
else
    check "маршрут в сеть туннеля ведёт через utun" no
fi

if [ "${FULL_TUNNEL}" = yes ]; then
    if netstat -rn -f inet 2>/dev/null | grep -q "^default.*utun"; then
        check "маршрут по умолчанию ведёт в туннель" yes
    else
        check "маршрут по умолчанию ведёт в туннель" no
    fi
else
    # В split-tunnel маршрут по умолчанию остаётся прежним: туннель забирает
    # только свою сеть.
    if netstat -rn -f inet 2>/dev/null | grep -q "^default.*utun"; then
        check "маршрут по умолчанию не тронут split-туннелем" no
    else
        check "маршрут по умолчанию не тронут split-туннелем" yes
    fi
fi

# Трафик: пакет в сеть туннеля уходит в туннель, и счётчик отправленных
# байтов растёт. Ответа может не быть — важно, что пакет ушёл.
GATEWAY="$(printf '%s' "${TUNNEL_ROUTE}" | awk '{print $2}')"
BEFORE_OUT="$(ipc_field "${SESSION_ID}" bytesIn)"
BEFORE_IN="$(ipc_field "${SESSION_ID}" bytesOut)"

if printf '%s' "${GATEWAY}" | grep -qE '^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$'; then
    ping -c 3 -W 2000 "${GATEWAY}" >/dev/null 2>&1 || true
fi
sleep 3

AFTER_OUT="$(ipc_field "${SESSION_ID}" bytesIn)"
AFTER_IN="$(ipc_field "${SESSION_ID}" bytesOut)"

# Трафик идёт, если вырос хотя бы один счётчик: направление счётчиков в
# разных источниках трактуется по-разному, а важно само движение данных.
if { [ -n "${AFTER_OUT}" ] && [ "${AFTER_OUT}" -gt "${BEFORE_OUT:-0}" ]; } ||
   { [ -n "${AFTER_IN}" ] && [ "${AFTER_IN}" -gt "${BEFORE_IN:-0}" ]; }; then
    check "через туннель идёт трафик" yes
else
    check "через туннель идёт трафик" no
    log "    счётчики: ${BEFORE_OUT}/${BEFORE_IN} → ${AFTER_OUT}/${AFTER_IN}"
fi

section "DNS во время туннеля"
# Главное требование: система должна разрешать имена и во время туннеля.
if dscacheutil -q host -a name example.com 2>/dev/null | grep -q "ip_address"; then
    check "системный DNS работает во время туннеля" yes
else
    check "системный DNS работает во время туннеля" no
fi

# Резолвер туннеля должен быть в системной конфигурации: иначе имя
# разрешается мимо туннеля.
TUNNEL_DNS="$(scutil --dns 2>/dev/null | grep -oE '10\.8\.[0-9]+\.[0-9]+' | head -1)"
if [ -n "${TUNNEL_DNS}" ]; then
    check "системный DNS указывает на резолвер туннеля" yes
else
    check "системный DNS указывает на резолвер туннеля" no
    log "    серверы DNS системы:"
    scutil --dns 2>/dev/null | grep "nameserver" | head -5 | sed 's/^/    /'
fi

section "Аварийное завершение помощника"
HELPER_PID="$(pgrep -f "${INSTALLED_HELPER}" | head -1)"
if [ -n "${HELPER_PID}" ]; then
    kill -9 "${HELPER_PID}" 2>/dev/null
    check "помощник убит" yes
else
    check "помощник убит" no
fi

# Ждём, пока launchd поднимет помощник заново: сбойное завершение должно
# приводить к восстановлению сетевого состояния при старте.
RESTARTED=no
for _ in $(seq 1 30); do
    NEW_PID="$(pgrep -f "${INSTALLED_HELPER}" | head -1)"
    if [ -n "${NEW_PID}" ] && [ "${NEW_PID}" != "${HELPER_PID}" ]; then
        RESTARTED=yes
        break
    fi
    sleep 1
done
check "помощник поднят заново системой" "${RESTARTED}"

sleep 3
if dns_restored; then
    check "системный DNS вернулся к исходному состоянию" yes
else
    check "системный DNS вернулся к исходному состоянию" no
fi

# После аварии маршрута в сеть туннеля быть не должно: интерфейс умер
# вместе с процессом.
if netstat -rn -f inet 2>/dev/null | grep -q "utun"; then
    check "маршрут в сеть туннеля снят" no
else
    check "маршрут в сеть туннеля снят" yes
fi

section "Проверка доступа постороннего пользователя"
# Сокет доступен только своему владельцу, поэтому посторонний отвергается
# уже правами на файл. Проверка UID в помощнике — второй рубеж: сокет
# с правами 0600 не даёт постороннему дойти до проверки идентификатора.
SOCKET_MODE="$(stat -f '%Lp' "${SOCKET}" 2>/dev/null)"
if [ "${SOCKET_MODE}" = "600" ]; then
    check "сокет помощника закрыт для всех, кроме владельца" yes
else
    check "сокет помощника закрыт для всех, кроме владельца" no
fi

SOCKET_OWNER="$(stat -f '%Su' "${SOCKET}" 2>/dev/null)"
if [ "${SOCKET_OWNER}" = "${SUDO_USER:-$(id -un)}" ]; then
    check "владелец сокета — разрешённый пользователь" yes
else
    check "владелец сокета — разрешённый пользователь" no
fi

if sudo -u nobody "${HELPER_BIN}" --ipc ping --socket "${SOCKET}" >/dev/null 2>&1; then
    check "посторонний пользователь отвергнут" no
else
    check "посторонний пользователь отвергнут" yes
fi

section "Удаление помощника"
if "${SCRIPT_DIR}/install-helper.sh" --uninstall --yes >/tmp/zae-e2e-uninstall.log 2>&1; then
    check "помощник удалён" yes
else
    check "помощник удалён" no
    tail -20 /tmp/zae-e2e-uninstall.log
fi

if [ ! -e "${SOCKET}" ]; then
    check "сокет удалён" yes
else
    check "сокет удалён" no
fi

if dns_restored; then
    check "системный DNS не изменён" yes
else
    check "системный DNS не изменён" no
fi

section "Итог"
log "Пройдено: ${PASSED}, провалено: ${FAILED}"
if [ "${FAILED}" -gt 0 ]; then
    exit 1
fi
log "Сценарий пройден целиком"
