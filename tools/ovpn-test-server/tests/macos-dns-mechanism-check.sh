#!/usr/bin/env bash
# Диагностика механизма применения DNS на macOS.
#
# Ядро OpenVPN 3 записывает DNS туннеля в конфигурацию primary-сетевого
# сервиса (Setup:/Network/Service/<uuid>/DNS) и уведомляет систему
# (SCDynamicStoreNotifyValue Setup:/Network/Global/IPv4). На macOS 27 эта
# запись не приводит к изменению эффективного DNS: система возвращает
# прежнее значение сервера.
#
# Скрипт определяет, какой способ применения DNS работает на этой системе:
#   1. запись в Setup-зону динамического хранилища (способ ядра OpenVPN 3);
#   2. запись в State-зону динамического хранилища;
#   3. networksetup -setdnsservers (конфигурация сервиса в preferences.plist).
#
# Запуск требует прав root:
#   sudo ./tools/ovpn-test-server/tests/macos-dns-mechanism-check.sh
#
# Исходные настройки DNS сохраняются и восстанавливаются автоматически.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
HELPER="${REPO_ROOT}/native/build/macos-arm64/helper/zae-helper"
LOG_DIR="${REPO_ROOT}/native/build/macos-arm64/dns-check"
TEST_SERVER="10.8.0.1"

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

dns_state() {
  "${HELPER}" --dns-state
}

effective_servers() {
  scutil --dns | grep -E 'nameserver\[[0-9]+\]' | awk '{print $3}' | sort -u | tr '\n' ' ' || true
}

# Имя primary-сервиса в терминах networksetup: UUID -> UserDefinedName.
service_name_by_uuid() {
  python3 - "$1" <<'PY'
import plistlib, sys
uuid = sys.argv[1]
with open('/Library/Preferences/SystemConfiguration/preferences.plist', 'rb') as handle:
    preferences = plistlib.load(handle)
services = preferences.get('NetworkServices', {})
if uuid in services:
    print(services[uuid].get('UserDefinedName', ''))
PY
}

PRIMARY_UUID=$(dns_state | awk -F': ' '/^primary-service:/ {print $2}')
if [[ -z "${PRIMARY_UUID}" ]]; then
  echo "Не удалось определить primary-сервис" >&2
  exit 1
fi

SERVICE_NAME=$(service_name_by_uuid "${PRIMARY_UUID}")
ORIGINAL_SETUP=$(dns_state | awk -F': ' '/^setup-servers:/ {print $2}')
ORIGINAL_SERVICE_DNS=""
if [[ -n "${SERVICE_NAME}" ]]; then
  ORIGINAL_SERVICE_DNS=$(networksetup -getdnsservers "${SERVICE_NAME}" 2>/dev/null | tr '\n' ' ' || true)
fi

echo "Primary-сервис: ${PRIMARY_UUID} (${SERVICE_NAME:-имя неизвестно})"
echo "Исходный Setup-зона DNS: ${ORIGINAL_SETUP:-<пусто>}"
echo "Исходный networksetup DNS: ${ORIGINAL_SERVICE_DNS:-<пусто>}"
echo "Исходный эффективный DNS: $(effective_servers)"

restore() {
  echo
  echo "=== Восстановление исходных настроек ==="
  if [[ -n "${SERVICE_NAME}" ]]; then
    if [[ -n "${ORIGINAL_SERVICE_DNS}" ]]; then
      # shellcheck disable=SC2086
      networksetup -setdnsservers "${SERVICE_NAME}" ${ORIGINAL_SERVICE_DNS} >/dev/null 2>&1 ||
        networksetup -setdnsservers "${SERVICE_NAME}" empty >/dev/null 2>&1 || true
    else
      networksetup -setdnsservers "${SERVICE_NAME}" empty >/dev/null 2>&1 || true
    fi
  fi
  echo "Setup-зона DNS: $(dns_state | awk -F': ' '/^setup-servers:/ {print $2}')"
  if [[ -n "${SERVICE_NAME}" ]]; then
    echo "networksetup DNS: $(networksetup -getdnsservers "${SERVICE_NAME}" 2>/dev/null | tr '\n' ' ')"
  fi
  echo "Эффективный DNS: $(effective_servers)"
}
trap restore EXIT

# --- 1. Запись в Setup-зону -------------------------------------------------

echo
echo "=== 1. Запись в Setup-зону (способ ядра OpenVPN 3) ==="
"${HELPER}" --dns-set setup "${TEST_SERVER}" || echo "запись не удалась"
sleep 2
dns_state
echo "Эффективный DNS: $(effective_servers)"

# --- 2. Запись в State-зону -------------------------------------------------

echo
echo "=== 2. Запись в State-зону ==="
"${HELPER}" --dns-set state "${TEST_SERVER}" || echo "запись не удалась"
sleep 2
dns_state
echo "Эффективный DNS: $(effective_servers)"

# --- 3. networksetup ---------------------------------------------------------

echo
echo "=== 3. networksetup -setdnsservers ==="
if [[ -z "${SERVICE_NAME}" ]]; then
  echo "Имя сервиса неизвестно: проверка пропущена"
else
  networksetup -setdnsservers "${SERVICE_NAME}" "${TEST_SERVER}" || echo "команда не удалась"
  sleep 2
  dns_state
  echo "Эффективный DNS: $(effective_servers)"
fi

echo
echo "Диагностика завершена. Рабочий способ — тот, после которого эффективный DNS"
echo "содержит ${TEST_SERVER}."
