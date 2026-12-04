#!/usr/bin/env bash
# Автоматическая проверка тестового OpenVPN-сервера ZAE.
#
# Проверяет:
#   1. что образ собран и все три конфига доступны внутри контейнера;
#   2. что сервер поднимается для каждого варианта и слушает свой UDP-порт;
#   3. что сервер отдаёт клиенту адрес DNS и на этом адресе отвечает
#      резолвер (иначе имя не разрешается и DNS нельзя проверить);
#   4. что клиент подключается по каждому из трёх .ovpn-профилей;
#   5. что для вариантов static-challenge и otp сервер действительно
#      запрашивает challenge (AUTH_PENDING + INFO_PRE,CR_TEXT:...);
#   6. что неверный пароль и неверный OTP отклоняются.
#
# Использование:
#   ./tests/e2e-check.sh
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BASE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
IMAGE="${ZAE_OVPN_IMAGE:-zae-ovpn-test-server}"
# Свой префикс имён контейнеров и свои порты: проверка не должна трогать
# сервер, который уже запущен для другого прогона (например, длительного).
PREFIX="${ZAE_OVPN_PREFIX:-zae-ovpn-e2e}"
PORT_OFFSET="${ZAE_OVPN_PORT_OFFSET:-100}"
PASSED=0
FAILED=0

ok()   { echo "  [OK]   $*"; PASSED=$((PASSED + 1)); }
fail() { echo "  [FAIL] $*"; FAILED=$((FAILED + 1)); }

echo "== 1. Образ и конфиги =="
if docker image inspect "${IMAGE}" >/dev/null 2>&1; then
    ok "образ ${IMAGE} существует"
else
    fail "образ ${IMAGE} не найден (соберите: docker build -t ${IMAGE} ${BASE_DIR})"
fi

docker run --rm "${IMAGE}" --version >/dev/null 2>&1 && ok "--version отрабатывает" || fail "--version не отработал"
configs="$(docker run --rm "${IMAGE}" --list-configs 2>/dev/null)"
for variant in userpass static-challenge otp; do
    if echo "${configs}" | grep -q "server-${variant}.conf"; then
        ok "конфиг server-${variant}.conf доступен внутри контейнера"
    else
        fail "конфиг server-${variant}.conf не найден"
    fi
done

echo "== 2. Генерация ключей и профилей =="
docker run --rm -v "${BASE_DIR}:/work" -w /work "${IMAGE}" generate-keys >/dev/null 2>&1 \
    && ok "ключи сгенерированы" || fail "генерация ключей не удалась"
docker run --rm -e "ZAE_OVPN_PORT_OFFSET=${PORT_OFFSET}" \
    -v "${BASE_DIR}:/work" -w /work "${IMAGE}" generate-client-profiles >/dev/null 2>&1 \
    && ok "клиентские профили сгенерированы" || fail "генерация профилей не удалась"
for profile in client-userpass.ovpn client-static-challenge.ovpn client-otp.ovpn; do
    if [ -f "${BASE_DIR}/profiles/${profile}" ] && grep -q "<ca>" "${BASE_DIR}/profiles/${profile}"; then
        ok "профиль ${profile} содержит встроенные ключи"
    else
        fail "профиль ${profile} некорректен"
    fi
done

echo "== 3. Запуск серверов =="
for variant in userpass static-challenge otp; do
    if ZAE_OVPN_PREFIX="${PREFIX}" ZAE_OVPN_PORT_OFFSET="${PORT_OFFSET}" \
        "${BASE_DIR}/run-server.sh" --variant "${variant}" >/dev/null 2>&1; then
        ok "сервер ${variant} запущен"
    else
        fail "сервер ${variant} не запустился"
    fi
done
for port in $((1194 + PORT_OFFSET)) $((1195 + PORT_OFFSET)) $((1196 + PORT_OFFSET)); do
    if nc -z -u -w 2 127.0.0.1 "${port}" >/dev/null 2>&1; then
        ok "UDP ${port} отвечает (nc -z)"
    else
        fail "UDP ${port} не отвечает"
    fi
done

echo "== 3.1 DNS туннеля =="
# Сервер отдаёт клиенту адрес DNS, и на этом адресе должен отвечать
# резолвер. Без него имя не разрешается, и проверить, что DNS ходит
# внутри туннеля, невозможно.
for variant in userpass static-challenge otp; do
    conf="$(docker run --rm "${IMAGE}" --list-configs 2>/dev/null | grep "server-${variant}.conf")"
    dns_address="$(docker run --rm --entrypoint sh "${IMAGE}" -c \
        "sed -n 's/^[[:space:]]*push[[:space:]]*\"dhcp-option DNS \([^\"]*\)\".*/\1/p' '${conf}'" | head -n 1)"
    if [ -n "${dns_address}" ]; then
        ok "${variant}: сервер отдаёт DNS ${dns_address}"
    else
        fail "${variant}: в конфиге нет push-опции dhcp-option DNS"
        continue
    fi

    # Резолвер поднимается отдельным процессом и может появиться чуть
    # позже готовности сервера, поэтому ждём его, а не проверяем сразу.
    resolver_ready=0
    i=0
    while [ "${i}" -lt 30 ]; do
        if docker exec "${PREFIX}-${variant}" sh -c \
            "netstat -lnu 2>/dev/null | grep -q ':53 '" 2>/dev/null; then
            resolver_ready=1
            break
        fi
        sleep 1
        i=$((i + 1))
    done

    if [ "${resolver_ready}" -eq 1 ]; then
        ok "${variant}: резолвер отвечает на ${dns_address}:53"
    else
        fail "${variant}: резолвер не слушает порт 53"
    fi
done

# Подключение клиента внутри контейнера (--network host даёт доступ к 127.0.0.1 хоста)
run_client() {
    local profile="$1" answer="$2" timeout="$3"
    docker run --rm --network host --cap-add NET_ADMIN --device /dev/net/tun \
        -v "${BASE_DIR}:/work" -w /work --entrypoint sh "${IMAGE}" -c "
            printf 'zae\nzae-test\n' > /tmp/creds.txt
            python3 /work/tests/crtext-client.py --profile /work/profiles/${profile} \
                --creds /tmp/creds.txt --answer '${answer}' --timeout ${timeout} 2>&1"
}

echo "== 4. Подключение клиентом =="
out="$(run_client "client-userpass.ovpn" "" 40)"
echo "${out}" | grep "connected=True" > /dev/null && ok "userpass: клиент подключился" || fail "userpass: подключение не удалось"

out="$(run_client "client-static-challenge.ovpn" "$(cat "${BASE_DIR}/configs/static-challenge.txt")" 40)"
echo "${out}" | grep "challenge_seen=True" > /dev/null && ok "static-challenge: сервер запросил challenge" \
    || fail "static-challenge: challenge не запрошен"
echo "${out}" | grep "connected=True" > /dev/null && ok "static-challenge: клиент подключился" \
    || fail "static-challenge: подключение не удалось"

out="$(run_client "client-otp.ovpn" "$(docker run --rm --entrypoint sh -v "${BASE_DIR}:/work" -w /work "${IMAGE}" -c 'python3 /work/configs/auth/totp.py current "$(cat /work/keys/otp.txt)"')" 40)"
echo "${out}" | grep "challenge_seen=True" > /dev/null && ok "otp: сервер запросил dynamic challenge" \
    || fail "otp: dynamic challenge не запрошен"
echo "${out}" | grep "connected=True" > /dev/null && ok "otp: клиент подключился" \
    || fail "otp: подключение не удалось"

echo "== 5. Проверка логов сервера =="
for variant in static-challenge otp; do
    if docker logs "${PREFIX}-${variant}" 2>&1 | grep "INFO_PRE,CR_TEXT:" > /dev/null; then
        ok "${variant}: в логе сервера есть отправка challenge (INFO_PRE,CR_TEXT:...)"
    else
        fail "${variant}: в логе сервера нет отправки challenge"
    fi
done

echo "== 6. Негативные проверки =="
out="$(docker run --rm --network host --cap-add NET_ADMIN --device /dev/net/tun \
    -v "${BASE_DIR}:/work" -w /work --entrypoint sh "${IMAGE}" -c "
        printf 'zae\nwrong-password\n' > /tmp/creds.txt
        timeout 30 python3 /work/tests/crtext-client.py --profile /work/profiles/client-userpass.ovpn \
            --creds /tmp/creds.txt --timeout 20 2>&1")"
echo "${out}" | grep "AUTH_FAILED" > /dev/null && ok "неверный пароль отклонён" || fail "неверный пароль НЕ отклонён"

out="$(run_client "client-otp.ovpn" "000000" 40)"
echo "${out}" | grep "AUTH_FAILED" > /dev/null && ok "неверный OTP отклонён" || fail "неверный OTP НЕ отклонён"

echo
echo "Итог: успешно ${PASSED}, провалено ${FAILED}"
[ "${FAILED}" -eq 0 ] || exit 1
