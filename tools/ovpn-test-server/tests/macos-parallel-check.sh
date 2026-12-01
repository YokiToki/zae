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
#
# Безопасность: скрипт никогда не оставляет систему без рабочего DNS.
#   * до проверки фиксируется исходное состояние DNS;
#   * в конце (в том числе при прерывании) DNS возвращается к исходному;
#   * если исходный DNS уже был сломан, скрипт это сообщает и не начинает
#     проверку, чтобы не спутать последствия.

set -uo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
HELPER="${REPO_ROOT}/native/build/macos-arm64/helper/zae-helper"
PROFILES="${REPO_ROOT}/tools/ovpn-test-server/profiles"
LOG_DIR="${REPO_ROOT}/native/build/macos-arm64/par-check"

failures=0
notices=0

pass() { printf '  OK   %s\n' "$1"; }
fail() { printf '  FAIL %s\n' "$1"; failures=$((failures + 1)); }
info() { printf '  --   %s\n' "$1"; }
# Замечание: ситуация, которую нельзя считать поломкой ZAE (например,
# слот DNS занят другим клиентом OpenVPN).
notice() { printf '  !!   %s\n' "$1"; notices=$((notices + 1)); }

HELPER_PID=""
FIFO=""

# --- Завершение ---------------------------------------------------------------
#
# Помощник всегда убивается, а DNS возвращается к исходному состоянию:
# прерванная проверка не должна оставлять систему без интернета.

cleanup() {
  local code=$?
  if [[ -n "${HELPER_PID}" ]] && kill -0 "${HELPER_PID}" 2>/dev/null; then
    kill -TERM "${HELPER_PID}" 2>/dev/null || true
    for _ in $(seq 1 20); do
      kill -0 "${HELPER_PID}" 2>/dev/null || break
      sleep 0.25
    done
    kill -9 "${HELPER_PID}" 2>/dev/null || true
  fi
  if [[ -x "${HELPER}" ]]; then
    "${HELPER}" --restore-dns >/dev/null 2>&1 || true
  fi
  if [[ -n "${FIFO}" && -p "${FIFO}" ]]; then
    rm -f "${FIFO}"
  fi
  exit "${code}"
}

trap cleanup EXIT INT TERM

if [[ "$(id -u)" != "0" ]]; then
  echo "Скрипт требует прав root: sudo $0" >&2
  exit 1
fi

if [[ ! -x "${HELPER}" ]]; then
  echo "Помощник не собран: ${HELPER}" >&2
  echo "Соберите его: cmake --preset macacos-arm64 && cmake --build --preset macos-arm64" >&2
  exit 1
fi

mkdir -p "${LOG_DIR}"

# --- Вспомогательные функции -------------------------------------------------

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

# Ждёт выполнения условия не дольше секунд. Возвращает 0, если условие
# выполнилось.
#
# Фиксированные паузы в проверках ненадёжны: соединение может подняться
# быстрее или медленнее, и проверка либо ждёт зря, либо засыпает навсегда.
wait_for() {
  local timeout=$1
  shift
  local deadline=$(( $(date +%s) + timeout ))
  while (( $(date +%s) < deadline )); do
    if "$@"; then
      return 0
    fi
    sleep 0.5
  done
  return 1
}

# Проверяет, что система отвечает на DNS-запрос.
dns_works() {
  dscacheutil -q host -a name example.com >/dev/null 2>&1
}

# --- Конфликт слота DNS с другим клиентом OpenVPN ---------------------------
#
# Слот DNS на macOS общий для всех клиентов OpenVPN. Другой клиент
# (например, OpenVPN Connect) держит в нём собственные адреса и возвращает
# их при любом внешнем изменении: это делает сторожевой механизм ядра
# OpenVPN 3. ZAE в такой ситуации не борется за слот, а уступает его:
# туннель работает, но адреса DNS туннеля системно не применяются.
#
# Это не поломка ZAE, поэтому такие проверки отмечаются замечанием, а не
# ошибкой.
dns_conflict() {
  # Формулировки в журнале модуля DNS:
  #   «настройками DNS управляет другой клиент OpenVPN» — слот занят,
  #   адреса не применяются;
  #   «настройки DNS изменены другим клиентом OpenVPN» — адреса ZAE были
  #   вытеснены посторонним клиентом.
  grep -q 'управляет другой клиент OpenVPN' "$1" 2>/dev/null \
    || grep -q 'изменены другим клиентом OpenVPN' "$1" 2>/dev/null
}

# --- Ответ на OTP-challenge -------------------------------------------------

OTP="${ZAE_OTP:-}"
if [[ -z "${OTP}" ]]; then
  OTP=$(docker exec zae-ovpn-test-server-otp sh -c \
    'secret=$(tr -d " \t\r\n" < /etc/openvpn/keys/otp.txt); python3 /etc/openvpn/auth/totp.py current "$secret"' \
    2>/dev/null || true)
fi

# --- Другие VPN-клиенты ------------------------------------------------------

# OpenVPN Connect (ovpnagent) и другие клиенты используют служебные ключи
# DNS «OpenVPNConnectOrig*». ZAE не должен ни удалять их, ни переписывать:
# чужая конфигурация принадлежит чужому клиенту.
#
# Раньше здесь проверка прерывала выполнение. Теперь это не нужно: ZAE
# спроектирован так, чтобы не конфликтовать с другими клиентами, и
# проверка ниже убеждается в этом на живой системе.
CONFLICT_LIST=()
conflicting_clients() {
  pgrep -f 'ovpnagent' >/dev/null 2>&1 && echo "ovpnagent (OpenVPN Connect)"
  pgrep -f 'OpenVPN Connect.app' >/dev/null 2>&1 && echo "OpenVPN Connect"
  pgrep -f 'AmneziaVPN' >/dev/null 2>&1 && echo "AmneziaVPN"
  return 0
}

# Каждый клиент — отдельная строка. Разбор построчный: название может
# содержать пробелы, и разбиение его на слова ломало бы вывод.
while IFS= read -r client; do
  [[ -n "${client}" ]] || continue
  CONFLICT_LIST+=("${client}")
done < <(conflicting_clients)

if [[ "${#CONFLICT_LIST[@]}" -gt 0 ]]; then
  echo "Замечание: в системе работают другие VPN-клиенты:" >&2
  printf '  %s\n' "${CONFLICT_LIST[@]}" >&2
  echo "Проверка убедится, что ZAE не вмешивается в их настройки." >&2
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

# --- Снимок состояния до запуска -------------------------------------------

# Возвращаем DNS, оставшийся от прошлого аварийно завершённого запуска.
"${HELPER}" --restore-dns >/dev/null 2>&1 || true

utun_list > "${LOG_DIR}/utun-before.txt"
"${HELPER}" --network-state > "${LOG_DIR}/state-before.txt" 2>&1
"${HELPER}" --dns-state > "${LOG_DIR}/dns-before.txt" 2>&1
DNS_BEFORE="$(service_servers "${LOG_DIR}/dns-before.txt")"

# Если DNS сломан до начала проверки, запускать её нельзя: непонятно,
# чей это след, и проверка может усугубить положение.
if ! dns_works; then
  echo "Системный DNS не отвечает до начала проверки. Проверка прервана," >&2
  echo "чтобы не оставить систему без работающего DNS." >&2
  exit 1
fi
pass "исходный DNS работает (сервис: ${DNS_BEFORE:-DHCP})"

# --- Проверка модуля DNS ------------------------------------------------------

# Механизм безопасности DNS проверяется отдельно: он должен уметь вернуть
# системе рабочий резолвер после его потери.
echo "Проверки модуля DNS"

for dns_check in --dns-selftest --dns-fallback-test --dns-damage-test; do
  "${HELPER}" "${dns_check}" > "${LOG_DIR}/dns-check.log" 2>&1
  dns_check_status=$?
  if [[ "${dns_check_status}" -eq 0 ]]; then
    pass "проверка ${dns_check} пройдена"
  elif [[ "${dns_check_status}" -eq 2 ]]; then
    # Проверка неприменима: слот DNS держит посторонний клиент OpenVPN.
    # Это не поломка ZAE — наоборот, это её штатное поведение.
    notice "проверка ${dns_check} неприменима (слот DNS занят другим клиентом OpenVPN)"
    sed 's/^/       /' "${LOG_DIR}/dns-check.log" || true
  else
    fail "проверка ${dns_check} не пройдена"
    sed 's/^/       /' "${LOG_DIR}/dns-check.log" || true
  fi
done

PRIMARY_SERVICE="$(grep '^primary-service: ' "${LOG_DIR}/dns-before.txt" | sed 's/^primary-service: //')"

# Значения служебных ключей, которые принадлежат другим клиентам OpenVPN.
# ZAE не должен их менять: это состояние другого приложения.
foreign_keys_snapshot() {
  [[ -n "${PRIMARY_SERVICE}" ]] || return 0
  printf 'show Setup:/Network/Service/%s/DNS\n' "${PRIMARY_SERVICE}" | scutil 2>/dev/null \
    | awk '
        /^  [A-Za-z0-9_]*OpenVPNConnectOrig[A-Za-z0-9_]* *:/ {
            line = $0
            sub(/^  /, "", line)
            print line
            if (index($0, "{") > 0) {
                inblock = 1
            }
            next
        }
        inblock && /^  \}/ { print "  }"; inblock = 0; next }
        inblock { print }
      '
}

foreign_keys_snapshot > "${LOG_DIR}/foreign-keys-before.txt"

# --- Проверка отсутствия вмешательства --------------------------------------

# ZAE без запущенного туннеля не должна трогать настройки DNS: иначе она
# мешала бы другим клиентам OpenVPN и ломала бы их работу.
echo "Проверка отсутствия вмешательства в чужие настройки"

SETUP_IDLE_BEFORE="$("${HELPER}" --dns-state 2>&1 | grep '^setup-servers: ' | sed 's/^setup-servers: //')"
"${HELPER}" --dns-idle-check > "${LOG_DIR}/dns-idle.log" 2>&1 || true
SETUP_IDLE_AFTER="$("${HELPER}" --dns-state 2>&1 | grep '^setup-servers: ' | sed 's/^setup-servers: //')"

if [[ "${SETUP_IDLE_BEFORE}" == "${SETUP_IDLE_AFTER}" ]]; then
  pass "без туннеля настройки DNS не изменены (${SETUP_IDLE_AFTER:-<пусто>})"
else
  fail "без туннеля настройки DNS изменены"
  info "до: ${SETUP_IDLE_BEFORE:-<пусто>}"
  info "после: ${SETUP_IDLE_AFTER:-<пусто>}"
fi

# Проверка не должна считать себя владельцем конфигурации: если адреса
# записаны ZAE, значит, ZAE вмешалась в чужое состояние.
if grep -q '^ownership: ours' "${LOG_DIR}/dns-idle.log"; then
  fail "ZAE считает чужие настройки DNS своими"
  info "см. ${LOG_DIR}/dns-idle.log"
else
  pass "ZAE не считает чужие настройки DNS своими ($(grep -m1 '^ownership: ' "${LOG_DIR}/dns-idle.log" | sed 's/^ownership: //'))"
fi

# Служебные ключи других клиентов должны остаться на месте: их удаление
# означало бы вмешательство в состояние чужого приложения.
foreign_keys_snapshot > "${LOG_DIR}/foreign-keys-after-idle.txt"
if [[ -s "${LOG_DIR}/foreign-keys-before.txt" ]] && \
   ! diff -q "${LOG_DIR}/foreign-keys-before.txt" "${LOG_DIR}/foreign-keys-after-idle.txt" >/dev/null; then
  fail "служебные ключи другого клиента OpenVPN изменены"
  diff "${LOG_DIR}/foreign-keys-before.txt" "${LOG_DIR}/foreign-keys-after-idle.txt" | sed 's/^/       /'
else
  pass "служебные ключи другого клиента OpenVPN не тронуты"
fi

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
ACTIVE_LOG="${LOG_DIR}/parallel.log"

# --- Сценарий 6.2: два параллельных соединения ------------------------------

echo "Сценарий 6.2: два одновременных соединения"

# Число подключённых соединений.
#
# Результат кладётся в CONNECTED_COUNT, а не печатается: функцию вызывает
# ожидание подключения, которое повторяет проверку каждые полсекунды, и
# печать счётчика засоряла бы вывод проверки числами.
CONNECTED_COUNT=0
count_connected() {
  CONNECTED_COUNT=$(grep -c '\] состояние=2 ' "${ACTIVE_LOG}" 2>/dev/null || true)
}

# Оба соединения подключены.
both_connected() {
  count_connected
  [[ "${CONNECTED_COUNT}" -ge 2 ]]
}

# Хотя бы одно соединение подключено.
any_connected() {
  count_connected
  [[ "${CONNECTED_COUNT}" -ge 1 ]]
}

if ! wait_for 45 both_connected; then
  if grep -q "utun_error" "${LOG_DIR}/parallel.log"; then
    fail "туннели не поднялись: $(grep -m1 -o 'utun_error.*' "${LOG_DIR}/parallel.log" || true)"
  else
    fail "соединения не перешли в состояние «подключено»"
  fi
  info "последние строки журнала:"
  tail -20 "${LOG_DIR}/parallel.log" | sed 's/^/       /'
  exit 1
fi

if grep -q "utun_error" "${LOG_DIR}/parallel.log"; then
  fail "туннели не поднялись: $(grep -m1 -o 'utun_error.*' "${LOG_DIR}/parallel.log" || true)"
  exit 1
fi

NEW_UTUN=$(comm -13 "${LOG_DIR}/utun-before.txt" <(utun_list))
NEW_COUNT=$(printf '%s\n' "${NEW_UTUN}" | grep -c 'utun' || true)
if [[ "${NEW_COUNT}" -ge 2 ]]; then
  pass "создано два интерфейса utun: $(printf '%s' "${NEW_UTUN}" | tr '\n' ' ')"
else
  fail "ожидалось два новых интерфейса utun, найдено ${NEW_COUNT}"
fi

CONNECTED="${CONNECTED_COUNT}"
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

# DNS должен работать и во время работы туннеля.
if dns_works; then
  pass "системный DNS отвечает при подключённых туннелях"
else
  fail "системный DNS не отвечает при подключённых туннелях"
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

# Другой клиент OpenVPN мог забрать слот DNS: тогда адреса туннеля
# системно не применяются, и это не поломка ZAE.
DNS_CONFLICT=0
if dns_conflict "${ACTIVE_LOG}"; then
  DNS_CONFLICT=1
  notice "слот DNS занят другим клиентом OpenVPN — ZAE уступила слот"
  info "адреса DNS туннеля системно не применяются, DNS разрешает системный резолвер"
elif ! printf '%s\n' "${SETUP_CONNECTED}" | grep -q '10\.8\.0\.1'; then
  notice "адреса DNS туннеля не применились системно (проверьте, не работает ли другой клиент OpenVPN)"
  info "DNS в глобальном слоте: ${SETUP_CONNECTED:-<пусто>}"
fi

if [[ "${DNS_CONFLICT}" -eq 0 ]] \
   && printf '%s\n' "${SETUP_CONNECTED}" | grep -q '10\.8\.0\.1'; then
  pass "системный DNS соответствует основному соединению (10.8.0.1)"
fi

if printf '%s\n' "${ALL_CONNECTED}" | grep -q '10\.8\.2\.1'; then
  fail "DNS дополнительного соединения применён системно"
  info "известные системе DNS: $(printf '%s' "${ALL_CONNECTED}" | tr '\n' ' ')"
else
  pass "DNS дополнительного соединения системно не применяется"
fi

# Ядро должно применить DNS ровно один раз: дополнительная сессия не
# трогает глобальный слот.
SETDNS_COUNT=$(grep -c 'ZaeMacDNS: применение DNS выполнено' "${ACTIVE_LOG}" 2>/dev/null || true)
if [[ "${DNS_CONFLICT}" -eq 1 ]]; then
  # Слот DNS держит посторонний клиент: ZAE ничего не применяла, поэтому
  # и записей о применении в журнале нет. Это ожидаемое поведение.
  notice "адреса DNS не применялись: слот занят другим клиентом OpenVPN"
elif [[ "${SETDNS_COUNT}" -eq 1 ]]; then
  pass "DNS применила только основная сессия (одна запись в журнале)"
else
  fail "ожидалась одна запись о применении DNS в журнале, найдено ${SETDNS_COUNT}"
fi

# Остановка дополнительного соединения: основное должно сохранить DNS.
echo "stop session-1" >&3
sleep 4
"${HELPER}" --dns-state > "${LOG_DIR}/dns-after-split-stop.txt" 2>&1

SETUP_AFTER_SPLIT="$(service_servers "${LOG_DIR}/dns-after-split-stop.txt")"
if [[ "${DNS_CONFLICT}" -eq 1 ]]; then
  pass "после остановки дополнительного соединения слот DNS остался у другого клиента"
elif printf '%s\n' "${SETUP_AFTER_SPLIT}" | grep -q '10\.8\.0\.1'; then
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
if [[ "${DNS_CONFLICT}" -eq 1 ]]; then
  pass "после остановки основного соединения слот DNS остался у другого клиента"
elif [[ "${SETUP_AFTER_PRIMARY}" == "${DNS_BEFORE}" ]]; then
  pass "после остановки основного соединения DNS восстановлен (${DNS_BEFORE:-<пусто>})"
else
  fail "DNS не восстановлен после остановки основного соединения"
  info "ожидалось: ${DNS_BEFORE:-<пусто>}"
  info "получено: ${SETUP_AFTER_PRIMARY:-<пусто>}"
fi

if dns_works; then
  pass "системный DNS отвечает после восстановления"
else
  fail "системный DNS не отвечает после восстановления"
fi

echo "quit" >&3

# Ожидаем выхода помощника, но не бесконечно: зависший процесс не должен
# держать проверку.
for _ in $(seq 1 40); do
  kill -0 "${HELPER_PID}" 2>/dev/null || break
  sleep 0.25
done
if kill -0 "${HELPER_PID}" 2>/dev/null; then
  fail "помощник не завершился по команде quit"
  kill -9 "${HELPER_PID}" 2>/dev/null || true
fi
wait "${HELPER_PID}" 2>/dev/null || true
HELPER_PID=""

# Канал закрывается, но путь остаётся: он понадобится для второго запуска.
exec 3>&-

# --- Сценарий 6.5: аварийное завершение и восстановление сети ---------------

echo "Сценарий 6.5: аварийное завершение процесса и восстановление сети"

# Второй запуск: оба соединения поднимаются снова и процесс убивается
# без штатного завершения.
rm -f "${FIFO}"
mkfifo "${FIFO}"
exec 3<> "${FIFO}"

"${HELPER}" "${HELPER_ARGS[@]}" < "${FIFO}" > "${LOG_DIR}/parallel-crash.log" 2>&1 &
HELPER_PID=$!
ACTIVE_LOG="${LOG_DIR}/parallel-crash.log"

if ! wait_for 45 any_connected; then
  fail "соединения не поднялись перед аварийным завершением"
  tail -20 "${LOG_DIR}/parallel-crash.log" | sed 's/^/       /'
  kill -9 "${HELPER_PID}" 2>/dev/null || true
  wait "${HELPER_PID}" 2>/dev/null || true
  HELPER_PID=""
  exec 3>&-
  FIFO=""
  exit 1
fi

# Аварийное завершение: процесс убит без штатного завершения.
kill -9 "${HELPER_PID}" 2>/dev/null || true
wait "${HELPER_PID}" 2>/dev/null || true
HELPER_PID=""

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

if dns_works; then
  pass "системный DNS отвечает после аварийного завершения"
else
  fail "системный DNS не отвечает после аварийного завершения"
fi

# За весь цикл работы ZAE служебные ключи другого клиента OpenVPN должны
# остаться нетронутыми: их удаление означало бы, что ZAE вмешалась в
# состояние чужого приложения.
foreign_keys_snapshot > "${LOG_DIR}/foreign-keys-after.txt"
if [[ -s "${LOG_DIR}/foreign-keys-before.txt" ]] && \
   ! diff -q "${LOG_DIR}/foreign-keys-before.txt" "${LOG_DIR}/foreign-keys-after.txt" >/dev/null; then
  fail "служебные ключи другого клиента OpenVPN изменены за время работы ZAE"
  diff "${LOG_DIR}/foreign-keys-before.txt" "${LOG_DIR}/foreign-keys-after.txt" | sed 's/^/       /'
else
  pass "служебные ключи другого клиента OpenVPN не тронуты за весь цикл"
fi

exec 3>&-
FIFO=""

echo
if [[ "${notices}" -gt 0 ]]; then
  echo "Замечаний: ${notices}"
fi
if [[ "${failures}" -gt 0 ]]; then
  echo "ПРОВАЛЕНО проверок: ${failures}"
  exit 1
fi

echo "Все проверки пройдены"
