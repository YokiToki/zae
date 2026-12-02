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

# Сведения о туннеле, о которых сообщил помощник.
#
# Проверки опираются именно на них, а не на «любой utun» и не на «системный
# DNS»: на машине могут работать другие клиенты OpenVPN, и их туннели и
# настройки DNS не имеют отношения к ZAE.
TUN_IFACE=""
TUN_ADDRESSES=""
TUN_DNS_SERVERS=""
TUN_DNS_STATE=""
TUN_MTU=""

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
    DNS_SNAPSHOT="$(dns_servers)"
    ROUTE_SNAPSHOT="$(netstat -rn -f inet 2>/dev/null)"
}

# Печатает отсортированный список адресов DNS-серверов системы.
dns_servers() {
    scutil --dns 2>/dev/null | awk '/nameserver\[/ {print $3}' | sort -u
}

# Проверяет, что DNS вернулся к исходному состоянию.
#
# Сравниваются адреса DNS-серверов: после аварии помощника в системе не
# должно остаться серверов DNS туннеля. Полное сравнение вывода scutil
# не годится: на машине может работать сторонний клиент OpenVPN, и его
# сторожевой механизм меняет состав резолверов в зависимости от сети.
dns_restored() {
    local current
    current="$(dns_servers)"
    if [ -z "${DNS_SNAPSHOT}" ]; then
        return 1
    fi
    [ "${current}" = "${DNS_SNAPSHOT}" ]
}

# Проверяет, что адрес присутствует в системной конфигурации DNS.
system_dns_contains() {
    local address="$1"
    [ -n "${address}" ] || return 1
    scutil --dns 2>/dev/null | grep -qF "${address}"
}

# Печатает строки таблицы маршрутизации, относящиеся к интерфейсу.
#
# Имя интерфейса ищется во всех полях строки: в выводе netstat колонка
# Netif — не всегда последняя (у части маршрутов есть колонка Expire).
routes_for_iface() {
    local iface="$1"
    [ -n "${iface}" ] || return 0
    netstat -rn -f inet 2>/dev/null | awk -v iface="${iface}" '
        {
            for (i = 1; i <= NF; i++) {
                if ($i == iface) {
                    print
                    break
                }
            }
        }'
}

# Печатает интерфейс, через который система пошлёт трафик к адресу.
#
# На macOS полный туннель реализуется не маршрутом default, а парой
# 0.0.0.0/1 и 128.0.0.0/1, поэтому смотреть в таблицу маршрутизации
# бесполезно: правильный ответ даёт только выбор маршрута ядром системы.
route_iface_for() {
    local address="$1"
    route -n get "${address}" 2>/dev/null | awk '/^[[:space:]]*interface:/ {print $2; exit}'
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

# Идентификатор процесса помощника: по нему видно перезапуск службы.
# Перезапуск означает падение: сессии предыдущего экземпляра теряются.
HELPER_PID_AT_START="$(pgrep -f "${INSTALLED_HELPER}" | head -1)"
log "Помощник запущен, pid: ${HELPER_PID_AT_START:-<не найден>}"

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

section "Сведения о туннеле"
# Помощник сообщает, какой именно туннель он поднял: имя интерфейса,
# адреса, маршруты, DNS. Проверки дальше опираются на эти сведения, а не на
# «любой utun»: на машине могут работать другие клиенты OpenVPN.
#
# Сырой ответ помощника сохраняется: по нему видно, что именно он
# сообщил и что он сообщил вообще — пустой ответ и ответ без полей
# выглядят снаружи одинаково.
RAW_STATE=/tmp/zae-e2e-state.log
sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc state "${SESSION_ID}" \
    --socket "${SOCKET}" >"${RAW_STATE}" 2>&1 || true
log "Сырой ответ помощника (${RAW_STATE}):"
sed 's/^/    /' "${RAW_STATE}"

# Отказ по частоте подключений — не то же самое, что падение службы:
# помощник жив, но отвергает запросы. Причину нужно назвать прямо.
if grep -q "частоты подключений" "${RAW_STATE}" 2>/dev/null; then
    log "Помощник отверг запрос по пределу частоты подключений — это не падение службы"
fi

# Помощник жив и сессия на месте? Если служба падала и поднялась заново,
# сессий у неё уже нет, и все сведения о туннеле окажутся пустыми.
if sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc ping --socket "${SOCKET}" \
        >/dev/null 2>&1; then
    check "помощник отвечает по IPC после подключения" yes
else
    check "помощник отвечает по IPC после подключения" no
    log "    служба не отвечает: она упала или перезапустилась"
fi

SESSION_COUNT="$(sudo -u "${SUDO_USER:-$(id -un)}" "${HELPER_BIN}" --ipc list \
    --socket "${SOCKET}" 2>/dev/null | grep -m1 '^sessions=' | cut -d= -f2)"
log "Сессий у помощника: ${SESSION_COUNT:-<не определено>}"
if [ "${SESSION_COUNT}" = "1" ]; then
    check "сессия сохранилась у помощника" yes
else
    check "сессия сохранилась у помощника" no
fi

# Тот же процесс или новый? Смена идентификатора означает, что служба
# упала и была поднята заново: сессии при этом теряются.
HELPER_PID_NOW="$(pgrep -f "${INSTALLED_HELPER}" | head -1)"
log "Помощник сейчас, pid: ${HELPER_PID_NOW:-<не найден>}"
if [ -n "${HELPER_PID_NOW}" ] && [ "${HELPER_PID_NOW}" = "${HELPER_PID_AT_START}" ]; then
    check "помощник не перезапускался" yes
else
    check "помощник не перезапускался" no
    log "    служба упала и была поднята заново: сессии прежнего экземпляра потеряны"
fi

TUN_IFACE="$(ipc_field "${SESSION_ID}" tunnelInterface)"
TUN_ADDRESSES="$(ipc_field "${SESSION_ID}" tunnelAddresses)"
TUN_DNS_SERVERS="$(ipc_field "${SESSION_ID}" tunnelDnsServers)"
TUN_DNS_STATE="$(ipc_field "${SESSION_ID}" tunnelDnsState)"
TUN_MTU="$(ipc_field "${SESSION_ID}" tunnelMtu)"
log "Интерфейс: ${TUN_IFACE:-<не сообщён>}"
log "Адреса: ${TUN_ADDRESSES:-<не сообщены>}"
log "DNS серверы туннеля: ${TUN_DNS_SERVERS:-<не присланы>}"
log "Состояние системного DNS: ${TUN_DNS_STATE:-<не определено>}"
log "MTU: ${TUN_MTU:-<не определён>}"

if [ -n "${TUN_IFACE}" ]; then
    check "помощник сообщил имя интерфейса туннеля" yes
else
    check "помощник сообщил имя интерфейса туннеля" no
fi

if [ -n "${TUN_ADDRESSES}" ]; then
    check "помощник сообщил адреса туннеля" yes
else
    check "помощник сообщил адреса туннеля" no
fi

# Интерфейс должен существовать в системе именно под тем именем, которое
# сообщил помощник.
if [ -n "${TUN_IFACE}" ] && ifconfig "${TUN_IFACE}" >/dev/null 2>&1; then
    check "интерфейс туннеля существует в системе" yes
else
    check "интерфейс туннеля существует в системе" no
fi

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

# Другие клиенты OpenVPN на этой машине: их туннели видны как прочие utun.
# Они влияют на маршрутизацию и на слот системного DNS, поэтому о них надо
# знать: часть проверок на фоне постороннего туннеля не может быть
# выполнена в чистом виде.
FOREIGN_UTUN="$(netstat -rn -f inet 2>/dev/null | awk '
    {
        for (i = 1; i <= NF; i++) {
            if ($i ~ /^utun[0-9]+$/ && $i != iface) {
                print $i
                break
            }
        }
    }' iface="${TUN_IFACE}" | sort -u)"
if [ -n "${FOREIGN_UTUN}" ]; then
    log "На машине работают другие клиенты OpenVPN (интерфейсы: $(echo "${FOREIGN_UTUN}" | tr '\n' ' '))"
    log "Их туннели и настройки DNS ZAE не трогает: проверки идут по своему туннелю."
fi

# Маршруты именно своего туннеля: в таблице маршрутизации ищем строки,
# в которых интерфейсом указан интерфейс ZAE.
TUNNEL_ROUTES="$(routes_for_iface "${TUN_IFACE}")"
if [ -n "${TUNNEL_ROUTES}" ]; then
    log "Маршруты туннеля:"
    printf '%s\n' "${TUNNEL_ROUTES}" | sed 's/^/    /'
    check "в таблице маршрутов есть маршруты туннеля ZAE" yes
else
    check "в таблице маршрутов есть маршруты туннеля ZAE" no
fi

# Куда система направит трафик: в full-tunnel весь внешний трафик идёт
# через интерфейс ZAE, в split-tunnel — только сеть туннеля.
#
# Полный туннель на macOS делается не маршрутом default, а парой
# 0.0.0.0/1 и 128.0.0.0/1, поэтому ответ даёт выбор маршрута ядром
# системы, а не таблица маршрутизации.
OUTGOING_IFACE="$(route_iface_for 8.8.8.8)"

if [ "${FULL_TUNNEL}" = yes ]; then
    if [ "${OUTGOING_IFACE}" = "${TUN_IFACE}" ]; then
        check "весь внешний трафик идёт через туннель ZAE" yes
    elif printf '%s' "${FOREIGN_UTUN}" | grep -qF "${OUTGOING_IFACE}"; then
        # Маршрут выбрал посторонний клиент OpenVPN: оба подняли пары
        # /1 одинаковой длины, и система взяла чужую. Это конфликт двух
        # полных туннелей, а не дефект ZAE.
        check "весь внешний трафик идёт через туннель ZAE" no
        log "    трафик к 8.8.8.8 ушёл через чужой туннель ${OUTGOING_IFACE}: на машине два полных туннеля"
    else
        check "весь внешний трафик идёт через туннель ZAE" no
        log "    трафик к 8.8.8.8 уйдёт через интерфейс: ${OUTGOING_IFACE:-<нет>}"
    fi
else
    # В split-tunnel внешний трафик остаётся в обычной сети: туннель
    # забирает только свою сеть.
    if [ "${OUTGOING_IFACE}" != "${TUN_IFACE}" ]; then
        check "split-туннель не забрал внешний трафик" yes
    else
        check "split-туннель не забрал внешний трафик" no
    fi
fi

# Трафик: пакет в сеть туннеля уходит в туннель, и счётчики сессии
# растут. Ответа может не быть — важно, что пакет ушёл.
#
# Цель — адрес за пределами самого интерфейса, но внутри сети туннеля:
# маршрут к нему ведёт через интерфейс ZAE, поэтому пакет уходит в туннель,
# а не в обычную сеть. Это адрес сервера в сети туннеля (шлюз туннеля).
TUNNEL_IP="$(printf '%s' "${TUN_ADDRESSES}" | cut -d, -f1 | cut -d/ -f1)"
# Адрес сервера внутри сети туннеля: он объявлен сервером в push-опциях
# (как DNS-резолвер туннеля) и доступен только через туннель.
TUNNEL_PEER="$(printf '%s' "${TUN_DNS_SERVERS}" | cut -d, -f1)"
if ! printf '%s' "${TUNNEL_PEER}" | grep -qE '^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$'; then
    # Адрес не объявлен: берём шлюз маршрута к адресу туннеля.
    TUNNEL_PEER="$(route -n get "${TUNNEL_IP}" 2>/dev/null |
        awk '/^[[:space:]]*gateway:/ {print $2; exit}')"
fi
log "Цель трафика через туннель: ${TUNNEL_PEER:-<не определена>}"

BEFORE_OUT="$(ipc_field "${SESSION_ID}" bytesIn)"
BEFORE_IN="$(ipc_field "${SESSION_ID}" bytesOut)"

if printf '%s' "${TUNNEL_PEER}" | grep -qE '^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$'; then
    ping -c 3 -W 2000 "${TUNNEL_PEER}" >/dev/null 2>&1 || true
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
    log "    счётчики: ${BEFORE_OUT:-?} / ${BEFORE_IN:-?} → ${AFTER_OUT:-?} / ${AFTER_IN:-?}"
fi

section "DNS во время туннеля"
# Главное требование: система должна разрешать имена и во время туннеля.
if dscacheutil -q host -a name example.com 2>/dev/null | grep -q "ip_address"; then
    check "системный DNS работает во время туннеля" yes
else
    check "системный DNS работает во время туннеля" no
fi

# Состояние системного DNS задаёт политику ZAE:
#   applied — адреса DNS туннеля применены системно;
#   conflict — слот DNS принадлежит другому клиенту OpenVPN, ZAE уступил
#              его и системные настройки не менялись;
#   split   — сервер ограничил DNS доменами, системные настройки не менялись;
#   none    — сервер не прислал адреса DNS.
case "${TUN_DNS_STATE}" in
applied)
    TUNNEL_DNS="$(printf '%s' "${TUN_DNS_SERVERS}" | cut -d, -f1)"
    if [ -n "${TUNNEL_DNS}" ] &&
       scutil --dns 2>/dev/null | grep -qF "${TUNNEL_DNS}"; then
        check "системный DNS указывает на резолвер туннеля ZAE" yes
    else
        check "системный DNS указывает на резолвер туннеля ZAE" no
        log "    ожидался резолвер: ${TUNNEL_DNS:-<нет>}"
        scutil --dns 2>/dev/null | grep "nameserver" | head -5 | sed 's/^/    /'
    fi
    ;;
conflict)
    # Слот DNS занят посторонним клиентом OpenVPN. По политике ZAE не
    # борется за слот: системные настройки DNS не меняются, запросы
    # разрешает системный резолвер. Это ожидаемое поведение, а не сбой.
    #
    # Проверяем именно это: адрес DNS туннеля в системной конфигурации
    # отсутствует — значит ZAE действительно не полез в чужой слот.
    TUNNEL_DNS="$(printf '%s' "${TUN_DNS_SERVERS}" | cut -d, -f1)"
    if [ -z "${TUNNEL_DNS}" ] || ! system_dns_contains "${TUNNEL_DNS}"; then
        check "DNS слота у другого клиента OpenVPN: ZAE уступил и не ломал DNS" yes
    else
        check "DNS слота у другого клиента OpenVPN: ZAE уступил и не ломал DNS" no
        log "    адрес DNS туннеля найден в системной конфигурации: ${TUNNEL_DNS}"
    fi
    log "    DNS системы остался прежним, имя разрешает системный резолвер"
    ;;
split|none)
    # Системные настройки DNS меняться не должны: сервер либо ограничил
    # DNS доменами, либо не прислал адресов вовсе.
    TUNNEL_DNS="$(printf '%s' "${TUN_DNS_SERVERS}" | cut -d, -f1)"
    if [ -z "${TUNNEL_DNS}" ] || ! system_dns_contains "${TUNNEL_DNS}"; then
        check "системный DNS не изменён (split-DNS или без адресов)" yes
    else
        check "системный DNS не изменён (split-DNS или без адресов)" no
        log "    адрес DNS туннеля найден в системной конфигурации: ${TUNNEL_DNS}"
    fi
    ;;
*)
    check "состояние системного DNS определено" no
    log "    неизвестное состояние: ${TUN_DNS_STATE:-<пусто>}"
    ;;
esac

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

# После аварии маршрутов туннеля ZAE быть не должно: интерфейс умер
# вместе с процессом. Проверяются маршруты своего интерфейса, а не любые
# utun: посторонние туннели на машине могут остаться.
if [ -n "${TUN_IFACE}" ] && routes_for_iface "${TUN_IFACE}" | grep -q .; then
    check "маршруты туннеля ZAE сняты" no
else
    check "маршруты туннеля ZAE сняты" yes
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

section "Состояние службы"
# launchd хранит причину завершения последнего процесса службы: по ней
# видно, чем именно закончился помощник.
SERVICE_LABEL="system/io.github.yokitoki.zae"
if launchctl print "${SERVICE_LABEL}" >/tmp/zae-e2e-service.log 2>&1; then
    log "Состояние службы (${SERVICE_LABEL}):"
    grep -E "state =|pid =|runs =|last exit|program =" \
        /tmp/zae-e2e-service.log | sed 's/^/    /'
else
    log "Служба не зарегистрирована: ${SERVICE_LABEL}"
fi

section "Журнал помощника"
# Журнал службы виден только root, а разбирать провал удобнее по нему.
# Выгрузка идёт до удаления помощника: после удаления журнал остаётся,
# но снимать его уже не с чем.
HELPER_LOG=/var/log/zae-helper.log
HELPER_LOG_COPY=/tmp/zae-e2e-helper.log
if [ -r "${HELPER_LOG}" ]; then
    cp "${HELPER_LOG}" "${HELPER_LOG_COPY}" 2>/dev/null || true
elif [ -f "${HELPER_LOG}" ]; then
    # Файл есть, но читать его может только root — а сценарий под root.
    cat "${HELPER_LOG}" >"${HELPER_LOG_COPY}" 2>/dev/null || true
fi
if [ -s "${HELPER_LOG_COPY}" ]; then
    log "Подъёмы службы (с идентификаторами процессов):"
    grep "IPC-сервер запущен" "${HELPER_LOG_COPY}" | sed 's/^/    /'

    # Сколько раз служба поднималась: перезапуск после падения или
    # аварийного завершения виден по повторной записи о запуске сервера.
    STARTS="$(grep -c "IPC-сервер запущен" "${HELPER_LOG_COPY}" 2>/dev/null || echo 0)"
    log "Служба поднималась за прогон: ${STARTS} раз(а)"
    if [ "${STARTS}" -gt 1 ]; then
        log "    служба перезапускалась: сессии предыдущего экземпляра потеряны"
    fi

    log "Последние записи журнала помощника (${HELPER_LOG_COPY}):"
    tail -40 "${HELPER_LOG_COPY}" | sed 's/^/    /'
else
    log "Журнал помощника недоступен: ${HELPER_LOG}"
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
