#!/usr/bin/env bash
# Проверка сосуществования ZAE с другими клиентами OpenVPN на macOS.
#
# Проверяется главное требование: ZAE не должна вмешиваться в настройки
# постороннего клиента OpenVPN и не должна портить их своим присутствием.
#
# На машине с установленным OpenVPN Connect его `ovpnagent` работает
# постоянно и сам перезапускается. Он оставляет в настройках DNS
# primary-сервиса служебные ключи `OpenVPNConnectOrig*` — это признак того,
# что в системе работает другой клиент OpenVPN. Ключи принадлежат ему, и
# ZAE не должна их удалять.
#
# Проверка состоит из трёх частей:
#   1. без туннеля ZAE не меняет настройки DNS;
#   2. запись адресов ZAE сохраняет служебные ключи постороннего клиента;
#   3. после возврата исходных адресов ключи остаются на месте, а система
#      разрешает имена.
#
# Запуск требует прав root:
#   sudo ./tools/ovpn-test-server/tests/macos-dns-conflict-check.sh
#
# Безопасность: скрипт никогда не оставляет систему без рабочего DNS.
#   * до проверки фиксируется исходное состояние DNS;
#   * в конце (в том числе при прерывании) адреса возвращаются к исходным;
#   * после каждого шага проверяется, что система разрешает имена.

set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
HELPER="${REPO_ROOT}/native/build/macos-arm64/helper/zae-helper"
LOG_DIR="${REPO_ROOT}/native/build/macos-arm64/dns-conflict-check"

failures=0
pass() { printf '  OK   %s\n' "$1"; }
fail() { printf '  FAIL %s\n' "$1"; failures=$((failures + 1)); }
info() { printf '  --   %s\n' "$1"; }

mkdir -p "${LOG_DIR}"

if [[ "$(id -u)" != "0" ]]; then
  echo "Скрипт требует прав root: sudo $0" >&2
  exit 1
fi

if [[ ! -x "${HELPER}" ]]; then
  echo "Помощник не собран: ${HELPER}" >&2
  echo "Соберите его: cmake --preset macos-arm64 && cmake --build --preset macos-arm64" >&2
  exit 1
fi

# --- Вспомогательные функции -------------------------------------------------

# Система разрешает имена.
dns_works() {
  dscacheutil -q host -a name example.com >/dev/null 2>&1
}

# Ручные адреса DNS primary-сервиса.
setup_servers() {
  "${HELPER}" --dns-state 2>/dev/null | awk -F': ' '/^setup-servers:/ {print $2}'
}

# Служебные ключи постороннего клиента OpenVPN: только их, без остальных
# полей словаря настроек.
foreign_keys() {
  local uuid="$1"
  [[ -n "${uuid}" ]] || return 0
  printf 'show Setup:/Network/Service/%s/DNS\n' "${uuid}" | scutil 2>/dev/null \
    | awk '
        /^  [A-Za-z0-9_]*OpenVPNConnectOrig[A-Za-z0-9_]* *:/ {
            line = $0
            sub(/^  /, "", line)
            print line
            if (index($0, "{") > 0) { inblock = 1 }
            next
        }
        inblock && /^  \}/ { print "  }"; inblock = 0; next }
        inblock { print }
      '
}

# --- Исходное состояние ------------------------------------------------------

PRIMARY_UUID="$("${HELPER}" --dns-state 2>/dev/null | awk -F': ' '/^primary-service:/ {print $2}')"
if [[ -z "${PRIMARY_UUID}" ]]; then
  echo "Не удалось определить primary-сервис" >&2
  exit 1
fi

ORIGINAL_SERVERS="$(setup_servers)"
ORIGINAL_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"

echo "Primary-сервис: ${PRIMARY_UUID}"
echo "Исходные адреса DNS: ${ORIGINAL_SERVERS:-<пусто>}"
if [[ -n "${ORIGINAL_FOREIGN}" ]]; then
  echo "Обнаружены служебные ключи другого клиента OpenVPN:"
  printf '%s\n' "${ORIGINAL_FOREIGN}" | sed 's/^/  /'
else
  echo "Служебных ключей другого клиента OpenVPN нет"
fi

restore() {
  local code=$?
  echo
  echo "=== Возврат исходных настроек ==="
  if [[ -n "${ORIGINAL_SERVERS}" ]]; then
    # shellcheck disable=SC2086
    "${HELPER}" --dns-write ${ORIGINAL_SERVERS} >/dev/null 2>&1 ||
      echo "  не удалось вернуть адреса DNS автоматически" >&2
  else
    "${HELPER}" --dns-write "" >/dev/null 2>&1 || true
  fi
  echo "Адреса DNS: $(setup_servers)"
  echo "Служебные ключи:"
  foreign_keys "${PRIMARY_UUID}" | sed 's/^/  /'
  if dns_works; then
    echo "Система разрешает имена"
  else
    echo "ВНИМАНИЕ: система не разрешает имена" >&2
  fi
  exit "${code}"
}
trap restore EXIT INT TERM

if ! dns_works; then
  echo "Системный DNS не отвечает до начала проверки. Проверка прервана," >&2
  echo "чтобы не оставить систему без рабочего DNS." >&2
  exit 1
fi

# --- 1. Без туннеля настройки не меняются ------------------------------------

echo
echo "1. ZAE без туннеля"

"${HELPER}" --dns-idle-check > "${LOG_DIR}/idle.log" 2>&1 || true
AFTER_IDLE="$(setup_servers)"

if [[ "${AFTER_IDLE}" == "${ORIGINAL_SERVERS}" ]]; then
  pass "настройки DNS не изменились (${AFTER_IDLE:-<пусто>})"
else
  fail "настройки DNS изменились без работающего туннеля"
  info "ожидалось: ${ORIGINAL_SERVERS:-<пусто>}"
  info "получено: ${AFTER_IDLE:-<пусто>}"
fi

if grep -q '^ownership: ours' "${LOG_DIR}/idle.log"; then
  fail "ZAE считает чужие настройки DNS своими"
else
  pass "владение настройками определено верно ($(grep -m1 '^ownership: ' "${LOG_DIR}/idle.log" | sed 's/^ownership: //'))"
fi

if dns_works; then
  pass "система разрешает имена"
else
  fail "система не разрешает имена"
fi

# --- 2. Запись адресов сохраняет чужие служебные ключи -------------------------

echo
echo "2. Запись адресов DNS при постороннем клиенте"

TEST_SERVER="10.8.0.1"
"${HELPER}" --dns-write "${TEST_SERVER}" > "${LOG_DIR}/write.log" 2>&1 || true
sleep 2

AFTER_WRITE="$(setup_servers)"
if printf '%s\n' "${AFTER_WRITE}" | grep -q "${TEST_SERVER}"; then
  pass "адреса ZAE применены (${AFTER_WRITE})"
else
  fail "адреса ZAE не применены"
  info "ожидался адрес ${TEST_SERVER}"
  info "получено: ${AFTER_WRITE:-<пусто>}"
  sed 's/^/       /' "${LOG_DIR}/write.log" || true
fi

AFTER_WRITE_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"
if [[ -z "${ORIGINAL_FOREIGN}" ]]; then
  pass "чужих служебных ключей не было, проверять нечего"
elif [[ "${AFTER_WRITE_FOREIGN}" == "${ORIGINAL_FOREIGN}" ]]; then
  pass "служебные ключи другого клиента сохранены"
else
  fail "служебные ключи другого клиента изменены"
  diff <(printf '%s\n' "${ORIGINAL_FOREIGN}") <(printf '%s\n' "${AFTER_WRITE_FOREIGN}") | sed 's/^/       /'
fi

if dns_works; then
  pass "система разрешает имена после записи"
else
  fail "система не разрешает имена после записи"
fi

# --- 3. Возврат исходных адресов ----------------------------------------------

echo
echo "3. Возврат исходных адресов"

# shellcheck disable=SC2086
"${HELPER}" --dns-write ${ORIGINAL_SERVERS} > "${LOG_DIR}/restore.log" 2>&1 || true
sleep 2

AFTER_RESTORE="$(setup_servers)"
if [[ "${AFTER_RESTORE}" == "${ORIGINAL_SERVERS}" ]]; then
  pass "исходные адреса возвращены (${AFTER_RESTORE:-<пусто>})"
else
  fail "исходные адреса не возвращены"
  info "ожидалось: ${ORIGINAL_SERVERS:-<пусто>}"
  info "получено: ${AFTER_RESTORE:-<пусто>}"
fi

AFTER_RESTORE_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"
if [[ -z "${ORIGINAL_FOREIGN}" ]] || [[ "${AFTER_RESTORE_FOREIGN}" == "${ORIGINAL_FOREIGN}" ]]; then
  pass "служебные ключи другого клиента на месте"
else
  fail "служебные ключи другого клиента потеряны при возврате"
  diff <(printf '%s\n' "${ORIGINAL_FOREIGN}") <(printf '%s\n' "${AFTER_RESTORE_FOREIGN}") | sed 's/^/       /'
fi

if dns_works; then
  pass "система разрешает имена после возврата"
else
  fail "система не разрешает имена после возврата"
fi

# --- 4. Путь через динамическое хранилище ------------------------------------

echo
echo "4. Путь записи через динамическое хранилище"

"${HELPER}" --dns-store-write "${TEST_SERVER}" > "${LOG_DIR}/store-write.log" 2>&1 || true
sleep 2

AFTER_STORE="$(setup_servers)"
STORE_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"

if printf '%s\n' "${AFTER_STORE}" | grep -q "${TEST_SERVER}"; then
  pass "запись через динамическое хранилище применилась (${AFTER_STORE})"
else
  fail "запись через динамическое хранилище не применилась"
  info "см. ${LOG_DIR}/store-write.log"
fi

if [[ -z "${ORIGINAL_FOREIGN}" ]] || [[ "${STORE_FOREIGN}" == "${ORIGINAL_FOREIGN}" ]]; then
  pass "служебные ключи другого клиента сохранены"
else
  fail "служебные ключи другого клиента изменены"
  diff <(printf '%s\n' "${ORIGINAL_FOREIGN}") <(printf '%s\n' "${STORE_FOREIGN}") | sed 's/^/       /'
fi

# shellcheck disable=SC2086
"${HELPER}" --dns-write ${ORIGINAL_SERVERS} >/dev/null 2>&1 || true
sleep 1

if dns_works; then
  pass "система разрешает имена"
else
  fail "система не разрешает имена"
fi

echo
if [[ "${failures}" -gt 0 ]]; then
  echo "ПРОВАЛЕНО проверок: ${failures}"
  exit 1
fi

echo "Все проверки пройдены"
