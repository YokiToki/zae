#!/usr/bin/env bash
# Проверка сосуществования ZAE с другими клиентами OpenVPN на macOS.
#
# Проверяется главное требование: ZAE не должна вмешиваться в настройки
# постороннего клиента OpenVPN и не должна портить их своим присутствием.
#
# На машине с установленным OpenVPN Connect его `ovpnagent` работает
# постоянно и сам перезапускается. Пока его туннель активен, он держит в
# слоте DNS собственную конфигурацию и оставляет служебные ключи
# `OpenVPNConnectOrig*`. Ключи принадлежат ему, и ZAE не должна их ни
# удалять, ни переписывать.
#
# Проверка состоит из четырёх частей:
#   1. без туннеля ZAE не меняет настройки DNS;
#   2. при занятом слоте DNS ZAE уступает его другому клиенту и ничего не
#      меняет в чужих настройках;
#   3. прямая запись адресов сохраняет служебные ключи постороннего клиента;
#   4. после возврата исходных адресов ключи остаются на месте, а система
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
notices=0
pass() { printf '  OK   %s\n' "$1"; }
fail() { printf '  FAIL %s\n' "$1"; failures=$((failures + 1)); }
info() { printf '  --   %s\n' "$1"; }
# Замечание: ситуация, которую нельзя считать поломкой ZAE (например,
# слот DNS занят другим клиентом OpenVPN).
notice() { printf '  !!   %s\n' "$1"; notices=$((notices + 1)); }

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

# Ручные адреса DNS primary-сервиса (зона Setup).
setup_servers() {
  "${HELPER}" --dns-state 2>/dev/null | awk -F': ' '/^setup-servers:/ {print $2}'
}

# Есть ли в системе служебные ключи другого клиента OpenVPN.
foreign_artifacts() {
  [[ "$("${HELPER}" --dns-state 2>/dev/null | awk -F': ' '/^foreign-artifacts:/ {print $2}')" == "yes" ]]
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

# --- 2. Занятый слот DNS уступается другому клиенту ---------------------------

echo
echo "2. Занятый слот DNS"

TEST_SERVER="10.8.0.1"

"${HELPER}" --dns-apply "${TEST_SERVER}" > "${LOG_DIR}/apply.log" 2>&1
APPLY_CODE=$?
AFTER_APPLY="$(setup_servers)"
AFTER_APPLY_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"

if foreign_artifacts; then
  # Другой клиент OpenVPN держит слот. ZAE обязан его уступить: бороться
  # бессмысленно, чужой клиент вернёт свои адреса в течение секунды.
  if [[ "${APPLY_CODE}" -ne 0 ]]; then
    pass "ZAE уступил слот DNS другому клиенту OpenVPN"
    info "причина: $(sed -n 's/^Адреса DNS не применены: //p' "${LOG_DIR}/apply.log" | head -1)"
  else
    fail "ZAE применил адреса DNS, хотя слот занят другим клиентом OpenVPN"
    info "см. ${LOG_DIR}/apply.log"
  fi

  if [[ "${AFTER_APPLY}" == "${ORIGINAL_SERVERS}" ]]; then
    pass "настройки DNS чужого клиента не изменены (${AFTER_APPLY:-<пусто>})"
  else
    fail "настройки DNS изменены, хотя слот занят другим клиентом"
    info "ожидалось: ${ORIGINAL_SERVERS:-<пусто>}"
    info "получено: ${AFTER_APPLY:-<пусто>}"
  fi

  if [[ "${AFTER_APPLY_FOREIGN}" == "${ORIGINAL_FOREIGN}" ]]; then
    pass "служебные ключи другого клиента не тронуты"
  else
    fail "служебные ключи другого клиента изменены"
    diff <(printf '%s\n' "${ORIGINAL_FOREIGN}") \
         <(printf '%s\n' "${AFTER_APPLY_FOREIGN}") | sed 's/^/       /'
  fi
else
  # Слот свободен: адреса должны примениться.
  if [[ "${APPLY_CODE}" -eq 0 ]]; then
    pass "адреса DNS применены (${AFTER_APPLY})"
  else
    fail "адреса DNS не применены при свободном слоте"
    info "см. ${LOG_DIR}/apply.log"
  fi
fi

if dns_works; then
  pass "система разрешает имена"
else
  fail "система не разрешает имена"
fi

# --- 3. Прямая запись сохраняет чужие служебные ключи -------------------------

echo
echo "3. Прямая запись адресов DNS"

"${HELPER}" --dns-write "${TEST_SERVER}" > "${LOG_DIR}/write.log" 2>&1 || true
sleep 2

AFTER_WRITE="$(setup_servers)"
AFTER_WRITE_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"

if printf '%s\n' "${AFTER_WRITE}" | grep -q "${TEST_SERVER}"; then
  pass "адреса записаны (${AFTER_WRITE})"
elif [[ -n "${ORIGINAL_FOREIGN}" ]]; then
  # Прямая запись обходит правила ZAE и пишет адреса в общий слот. Если
  # слот держит посторонний клиент, его сторожевой поток вернёт свои
  # адреса в течение секунды — запись не удержится. Это ожидаемо: важно,
  # что чужие служебные ключи при этом целы.
  notice "прямая запись не удержалась — посторонний клиент вернул свои адреса"
  info "получено: ${AFTER_WRITE:-<пусто>}"
  sed 's/^/       /' "${LOG_DIR}/write.log" || true
else
  fail "адреса не применились системно, а постороннего клиента нет"
  info "получено: ${AFTER_WRITE:-<пусто>}"
  sed 's/^/       /' "${LOG_DIR}/write.log" || true
fi

if [[ -z "${ORIGINAL_FOREIGN}" ]]; then
  pass "чужих служебных ключей не было, проверять нечего"
elif [[ "${AFTER_WRITE_FOREIGN}" == "${ORIGINAL_FOREIGN}" ]]; then
  pass "служебные ключи другого клиента сохранены"
else
  fail "служебные ключи другого клиента изменены"
  diff <(printf '%s\n' "${ORIGINAL_FOREIGN}") \
       <(printf '%s\n' "${AFTER_WRITE_FOREIGN}") | sed 's/^/       /'
fi

if dns_works; then
  pass "система разрешает имена после записи"
else
  fail "система не разрешает имена после записи"
fi

# --- 4. Возврат исходных адресов ----------------------------------------------

echo
echo "4. Возврат исходных адресов"

# shellcheck disable=SC2086
"${HELPER}" --dns-write ${ORIGINAL_SERVERS} > "${LOG_DIR}/restore.log" 2>&1 || true
sleep 2

AFTER_RESTORE="$(setup_servers)"
if [[ "${AFTER_RESTORE}" == "${ORIGINAL_SERVERS}" ]]; then
  pass "исходные адреса возвращены (${AFTER_RESTORE:-<пусто>})"
else
  notice "исходные адреса не возвращены (проверьте, не занят ли слот другим клиентом)"
  info "ожидалось: ${ORIGINAL_SERVERS:-<пусто>}"
  info "получено: ${AFTER_RESTORE:-<пусто>}"
fi

AFTER_RESTORE_FOREIGN="$(foreign_keys "${PRIMARY_UUID}")"
if [[ -z "${ORIGINAL_FOREIGN}" ]] || [[ "${AFTER_RESTORE_FOREIGN}" == "${ORIGINAL_FOREIGN}" ]]; then
  pass "служебные ключи другого клиента на месте"
else
  fail "служебные ключи другого клиента потеряны при возврате"
  diff <(printf '%s\n' "${ORIGINAL_FOREIGN}") \
       <(printf '%s\n' "${AFTER_RESTORE_FOREIGN}") | sed 's/^/       /'
fi

if dns_works; then
  pass "система разрешает имена после возврата"
else
  fail "система не разрешает имена после возврата"
fi

echo
if [[ "${notices}" -gt 0 ]]; then
  echo "Замечаний: ${notices}"
fi
if [[ "${failures}" -gt 0 ]]; then
  echo "ПРОВАЛЕНО проверок: ${failures}"
  exit 1
fi

echo "Все проверки пройдены"
