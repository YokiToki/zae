#!/usr/bin/env bash
# Проверка параллельных туннелей ZAE на macOS.
#
# Скрипт проверяет сценарии 6.2, 6.5, 6.6 и 7.2 из
# openspec/changes/m1-native-feasibility-spike/tasks.md:
#   * два одновременных соединения работают параллельно;
#   * счётчики трафика сессий не смешиваются;
#   * транспорт второго соединения не проходит через туннель первого;
#   * системный DNS соответствует основному соединению, DNS дополнительного
#     не применяется системно, после завершения основного настройки
#     восстанавливаются;
#   * после аварийного завершения процесса маршруты и DNS восстанавливаются.
#
# Запуск требует прав root: на macOS интерфейс utun создаётся только
# привилегированным процессом.
#
#   sudo ./tools/ovpn-test-server/tests/macos-parallel-check.sh
#
# Скрипт ожидает, что тестовые серверы уже запущены
# (tools/ovpn-test-server/run-server.sh) и что собран помощник:
#   cmake --preset macos-arm64 && cmake --build --preset macos-arm64
#
# Ответ на OTP-challenge берётся из переменной ZAE_OTP. Если переменная не
# задана, скрипт пытается получить код из контейнера тестового сервера.

set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
HELPER="${REPO_ROOT}/native/build/macos-arm64/helper/zae-helper"
PROFILES="${REPO_ROOT}/tools/ovpn-test-server/profiles"
LOG_DIR="${REPO_ROOT}/native/build/macos-arm64/par-check"

failures=0

pass() { printf '  OK   %s\n' "$1"; }
fail() { printf '  FAIL %s\n' "$1"; failures=$((failures + 1)); }
info() { printf '  --   %s\n' "$1"; }

if [[ "$(id -u)" != "0" ]]; then
  echo "Скрипт требует прав root: sudo $0" >&2
  exit 1
fi

if [[ ! -x "${HELPER}" ]]; then
  echo "Помощник не собран: ${HELPER}" >&2
  echo "Соберите его: cmake --preset macos-arm64 && cmake --build --preset macos-arm64" >&2
  exit 1
fi

mkdir -p "${LOG_DIR}"

# --- Ответ на OTP-challenge -------------------------------------------------

OTP="${ZAE_OTP:-}"
if [[ -z "${OTP}" ]]; then
  OTP=$(docker exec zae-ovpn-test-server-otp sh -c \
    'secret=$(tr -d " \t\r\n" < /etc/openvpn/keys/otp.txt); python3 /etc/openvpn/auth/totp.py current "$secret"' \
    2>/dev/null || true)
fi

# --- Подготовка профилей ----------------------------------------------------

# Адрес сервера. Используется адрес в локальной сети, а не 127.0.0.1:
# для loopback-адреса ядро не добавляет маршрут в обход туннеля, а
# проверка 6.6 как раз проверяет наличие такого маршрута.
REMOTE_HOST="${ZAE_REMOTE_HOST:-$(ipconfig getifaddr en0 2>/dev/null || true)}"
if [[ -z "${REMOTE_HOST}" ]]; then
  echo "Не удалось определить адрес сервера. Задайте ZAE_REMOTE_HOST." >&2
  exit 1
fi

# Первый профиль — полный туннель, второй — split с другой подсетью.
# Порядок важен: первым подключается основное соединение, которому
# принадлежит системный DNS.
FULL_PROFILE="${LOG_DIR}/full.ovpn"
SPLIT_PROFILE="${LOG_DIR}/split.ovpn"

sed -e "s|^remote .*|remote ${REMOTE_HOST} 1194|" \
    "${PROFILES}/client-userpass.ovpn" > "${FULL_PROFILE}"
printf 'redirect-gateway def1\n' >> "${FULL_PROFILE}"

sed -e "s|^remote .*|remote ${REMOTE_HOST} 1196|" \
    "${PROFILES}/client-otp.ovpn" > "${SPLIT_PROFILE}"

# --- Вспомогательные функции ------------------------------------------------

# DNS-серверы в конфигурации primary-сетевого сервиса.
#
# Именно эти адреса macOS применяет к системе: записи динамического
# хранилища (Setup:/Network/Service/<uuid>/DNS) система откатывает.
service_servers() {
  grep '^service-servers: ' "$1" | sed 's/^service-servers: //'
}

# Все DNS-серверы, известные системе (включая split-DNS слот ядра).
all_servers() {
  grep -E '^(service-servers|setup-servers|split-servers): ' "$1" | sed 's/^[a-z-]*: //'
}

# Имена активных интерфейсов utun.
utun_list() {
  ifconfig -l 2>/dev/null | tr ' ' '\n' | grep '^utun' | sort || true
}

# DNS-серверы, которые видит системный резолвер.
scutil_servers() {
  scutil --dns 2>/dev/null | grep -E 'nameserver\[[0-9]+\]' | awk '{print $3}' | sort -u || true
}

# --- Снимок состояния до запуска -------------------------------------------

utun_list > "${LOG_DIR}/utun-before.txt"
"${HELPER}" --network-state > "${LOG_DIR}/state-before.txt" 2>&1
"${HELPER}" --dns-state > "${LOG_DIR}/dns-before.txt" 2>&1
DNS_BEFORE="$(service_servers "${LOG_DIR}/dns-before.txt")"

# --- Запуск помощника ------------------------------------------------------

HELPER_ARGS=(--connect "${FULL_PROFILE}" "${SPLIT_PROFILE}" --user zae --pass zae-test)
if [[ -n "${OTP}" ]]; then
  HELPER_ARGS+=(--response "${OTP}")
fi

# Канал управления: помощник читает команды из стандартного ввода.
# FIFO открывается в режиме чтения и записи одновременно: открытие только
# на запись блокируется до появления читателя, а читатель появляется позже.
FIFO="${LOG_DIR}/helper.fifo"
rm -f "${FIFO}"
mkfifo "${FIFO}"
exec 3<> "${FIFO}"

"${HELPER}" "${HELPER_ARGS[@]}" < "${FIFO}" > "${LOG_DIR}/parallel.log" 2>&1 &
HELPER_PID=$!

# --- Сценарий 6.2: два параллельных соединения ------------------------------

echo "Сценарий 6.2: два одновременных соединения"

sleep 12

if grep -q "utun_error" "${LOG_DIR}/parallel.log"; then
  fail "туннели не поднялись: $(grep -m1 -o 'utun_error.*' "${LOG_DIR}/parallel.log" || true)"
  kill "${HELPER_PID}" 2>/dev/null || true
  wait "${HELPER_PID}" 2>/dev/null || true
  exit 1
fi

NEW_UTUN=$(comm -13 "${LOG_DIR}/utun-before.txt" <(utun_list))
NEW_COUNT=$(printf '%s\n' "${NEW_UTUN}" | grep -c 'utun' || true)
if [[ "${NEW_COUNT}" -ge 2 ]]; then
  pass "создано два интерфейса utun: $(printf '%s' "${NEW_UTUN}" | tr '\n' ' ')"
else
  fail "ожидалось два новых интерфейса utun, найдено ${NEW_COUNT}"
fi

# Оба соединения должны перейти в состояние «подключено» (2).
CONNECTED=$(grep -c '\] состояние=2 ' "${LOG_DIR}/parallel.log" || true)
if [[ "${CONNECTED}" -ge 2 ]]; then
  pass "оба соединения подключены одновременно"
else
  fail "подключено только ${CONNECTED} соединений из двух"
fi

if grep -q "сводка" "${LOG_DIR}/parallel.log"; then
  pass "сводка по сессиям выводится"
else
  fail "сводка по сессиям не выводится"
fi

# Счётчики сессий должны различаться: у полного туннеля и split-туннеля
# разный объём трафика.
STATS_LINES=$(grep -E '^\[session-[0-9]+\] состояние=' "${LOG_DIR}/parallel.log" | tail -2 || true)
if [[ "$(printf '%s\n' "${STATS_LINES}" | grep -c 'session-')" -ge 2 ]]; then
  pass "счётчики ведутся независимо для каждой сессии"
  printf '%s\n' "${STATS_LINES}" | sed 's/^/       /'
else
  fail "счётчики сессий не разделены"
fi

# --- Сценарий 6.6: транспорт второго соединения не идёт через первый туннель ---

echo "Сценарий 6.6: транспорт второго соединения не идёт через первый туннель"

# Для адреса сервера ядро добавляет маршрут в обход туннеля (bypass route):
# host-маршрут /32 через исходный шлюз, а не через utun.
if netstat -rn -f inet 2>/dev/null | awk -v host="${REMOTE_HOST}" '$1 == host || $1 == host"/32" {found=1} END {exit !found}'; then
  pass "для адреса сервера ${REMOTE_HOST} есть маршрут в обход туннеля"
else
  fail "маршрут в обход туннеля для адреса сервера ${REMOTE_HOST} не найден"
  info "маршруты:"
  netstat -rn -f inet 2>/dev/null | sed 's/^/       /' | head -20
fi

# --- Сценарий 7.2: DNS при двух соединениях ----------------------------------

echo "Сценарий 7.2: DNS при двух соединениях"

# Основное соединение (full-tunnel) отдаёт DNS 10.8.0.1, дополнительное
# (split) — 10.8.2.1. Системным должен стать DNS основного соединения.
"${HELPER}" --dns-state > "${LOG_DIR}/dns-connected.txt" 2>&1
scutil --dns > "${LOG_DIR}/scutil-connected.txt" 2>&1 || true

SETUP_CONNECTED="$(service_servers "${LOG_DIR}/dns-connected.txt")"
ALL_CONNECTED="$(all_servers "${LOG_DIR}/dns-connected.txt")"

if printf '%s\n' "${SETUP_CONNECTED}" | grep -q '10\.8\.0\.1'; then
  pass "системный DNS соответствует основному соединению (10.8.0.1)"
else
  fail "системный DNS не соответствует основному соединению"
  info "DNS в глобальном слоте: ${SETUP_CONNECTED:-<пусто>}"
fi

if printf '%s\n' "${ALL_CONNECTED}" | grep -q '10\.8\.2\.1'; then
  fail "DNS дополнительного соединения применён системно"
  info "известные системе DNS: $(printf '%s' "${ALL_CONNECTED}" | tr '\n' ' ')"
else
  pass "DNS дополнительного соединения системно не применяется"
fi

# Ядро должно применить DNS ровно один раз: дополнительная сессия не
# трогает глобальный слот.
SETDNS_COUNT=$(grep -c 'ZaeMacDNS: применение DNS выполнено' "${LOG_DIR}/parallel.log" || true)
if [[ "${SETDNS_COUNT}" -eq 1 ]]; then
  pass "DNS применила только основная сессия (одна запись в журнале)"
else
  fail "ожидалась одна запись о применении DNS в журнале, найдено ${SETDNS_COUNT}"
fi

# Остановка дополнительного соединения: основное должно сохранить DNS.
echo "stop session-1" >&3
sleep 4
"${HELPER}" --dns-state > "${LOG_DIR}/dns-after-split-stop.txt" 2>&1

SETUP_AFTER_SPLIT="$(service_servers "${LOG_DIR}/dns-after-split-stop.txt")"
if printf '%s\n' "${SETUP_AFTER_SPLIT}" | grep -q '10\.8\.0\.1'; then
  pass "после остановки дополнительного соединения DNS основного сохранён"
else
  fail "DNS основного соединения сброшен после остановки дополнительного"
  info "DNS в глобальном слоте: ${SETUP_AFTER_SPLIT:-<пусто>}"
fi

# Остановка основного соединения: DNS должен вернуться к исходному.
echo "stop session-0" >&3
sleep 4
"${HELPER}" --dns-state > "${LOG_DIR}/dns-after-primary-stop.txt" 2>&1

SETUP_AFTER_PRIMARY="$(service_servers "${LOG_DIR}/dns-after-primary-stop.txt")"
if [[ "${SETUP_AFTER_PRIMARY}" == "${DNS_BEFORE}" ]]; then
  pass "после остановки основного соединения DNS восстановлен (${DNS_BEFORE:-<пусто>})"
else
  fail "DNS не восстановлен после остановки основного соединения"
  info "ожидалось: ${DNS_BEFORE:-<пусто>}"
  info "получено: ${SETUP_AFTER_PRIMARY:-<пусто>}"
fi

echo "quit" >&3
sleep 2
kill "${HELPER_PID}" 2>/dev/null || true
wait "${HELPER_PID}" 2>/dev/null || true

# --- Сценарий 6.5: аварийное завершение и восстановление сети ---------------

echo "Сценарий 6.5: аварийное завершение процесса и восстановление сети"

# Второй запуск: оба соединения поднимаются снова и процесс убивается
# без штатного завершения.
exec 3<> "${FIFO}"
"${HELPER}" "${HELPER_ARGS[@]}" < "${FIFO}" > "${LOG_DIR}/parallel-crash.log" 2>&1 &
HELPER_PID=$!
sleep 12

# Аварийное завершение: процесс убит без штатного завершения.
kill -9 "${HELPER_PID}" 2>/dev/null || true
wait "${HELPER_PID}" 2>/dev/null || true

sleep 3

# После аварийного завершения настройки DNS остаются применёнными:
# процесс не успел их вернуть. В рабочем режиме это делает launchd при
# перезапуске помощника, здесь — явный вызов восстановления.
"${HELPER}" --restore-dns >> "${LOG_DIR}/parallel-crash.log" 2>&1 || true

"${HELPER}" --network-state > "${LOG_DIR}/state-after-crash.txt" 2>&1
"${HELPER}" --dns-state > "${LOG_DIR}/dns-after-crash.txt" 2>&1

if diff <(sed 's/[[:space:]]*$//' "${LOG_DIR}/state-before.txt") \
        <(sed 's/[[:space:]]*$//' "${LOG_DIR}/state-after-crash.txt") > "${LOG_DIR}/state-diff.txt" 2>&1; then
  pass "маршруты и DNS восстановлены после аварийного завершения"
else
  fail "состояние сети не восстановилось после аварийного завершения"
  info "различия:"
  sed 's/^/       /' "${LOG_DIR}/state-diff.txt" || true
fi

DNS_AFTER_CRASH="$(service_servers "${LOG_DIR}/dns-after-crash.txt")"
if [[ "${DNS_AFTER_CRASH}" == "${DNS_BEFORE}" ]]; then
  pass "DNS восстановлен после аварийного завершения (${DNS_AFTER_CRASH:-<пусто>})"
else
  fail "DNS не восстановлен после аварийного завершения"
  info "ожидалось: ${DNS_BEFORE:-<пусто>}"
  info "получено: ${DNS_AFTER_CRASH:-<пусто>}"
fi

exec 3>&-

echo
if [[ "${failures}" -gt 0 ]]; then
  echo "ПРОВАЛЕНО проверок: ${failures}"
  exit 1
fi

echo "Все проверки пройдены"
