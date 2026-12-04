#!/usr/bin/env bash
# Управление тестовым OpenVPN-сервером ZAE в Docker.
#
# Использование:
#   ./run-server.sh --variant userpass          # запустить сервер (UDP 1194)
#   ./run-server.sh --variant static-challenge  # запустить сервер (UDP 1195)
#   ./run-server.sh --variant otp               # запустить сервер (UDP 1196)
#   ./run-server.sh --status [--variant ...]    # статус серверов
#   ./run-server.sh --stop [--variant ...]      # остановить сервер(ы)
#
# Переменные окружения:
#   ZAE_OVPN_IMAGE — имя/тег образа (по умолчанию zae-ovpn-test-server)
#   ZAE_OVPN_REMOTE — адрес, на который пробрасывается порт (по умолчанию 127.0.0.1)
#   ZAE_OVPN_PREFIX — префикс имён контейнеров (по умолчанию zae-ovpn-test-server).
#     Проверка e2e-check.sh задаёт свой префикс: она не должна трогать
#     сервер, который уже запущен для другого прогона.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGE="${ZAE_OVPN_IMAGE:-zae-ovpn-test-server}"
REMOTE="${ZAE_OVPN_REMOTE:-127.0.0.1}"
PREFIX="${ZAE_OVPN_PREFIX:-zae-ovpn-test-server}"
PORT_OFFSET="${ZAE_OVPN_PORT_OFFSET:-0}"
RUN_DIR="${SCRIPT_DIR}/.run"
READY_TIMEOUT="${ZAE_OVPN_READY_TIMEOUT:-30}"

VARIANT=""
ACTION="run"

usage() {
    cat <<'EOF'
Управление тестовым OpenVPN-сервером ZAE.

  run-server.sh --variant userpass|static-challenge|otp   запустить сервер
  run-server.sh --status [--variant ...]                   статус
  run-server.sh --stop [--variant ...]                     остановить
  run-server.sh --help                                     справка

Порты: userpass=1194, static-challenge=1195, otp=1196 (UDP).
EOF
}

port_for_variant() {
    case "$1" in
        userpass) echo 1194 ;;
        static-challenge) echo 1195 ;;
        otp) echo 1196 ;;
        *) echo "" ;;
    esac
}

container_name() { echo "${PREFIX}-$1"; }

log() { echo "[run-server] $*"; }

is_known_variant() {
    [ -n "$(port_for_variant "$1")" ]
}

while [ $# -gt 0 ]; do
    case "$1" in
        --variant)
            VARIANT="${2:-}"
            shift 2
            ;;
        --variant=*)
            VARIANT="${1#--variant=}"
            shift
            ;;
        --stop)
            ACTION="stop"
            shift
            ;;
        --status)
            ACTION="status"
            shift
            ;;
        --help|-h)
            usage
            exit 0
            ;;
        *)
            echo "Неизвестный аргумент: $1" >&2
            usage
            exit 2
            ;;
    esac
done

if [ -n "${VARIANT}" ] && ! is_known_variant "${VARIANT}"; then
    echo "Неизвестный вариант: ${VARIANT} (доступны: userpass, static-challenge, otp)" >&2
    exit 2
fi

mkdir -p "${RUN_DIR}"

# Ключи генерируются при необходимости (идемпотентно)
ensure_keys() {
    if [ -f "${SCRIPT_DIR}/keys/server.crt" ] && [ -f "${SCRIPT_DIR}/keys/client.crt" ]; then
        return 0
    fi
    log "Ключи не найдены — генерирую (docker run ... generate-keys)"
    docker run --rm -v "${SCRIPT_DIR}:/work" -w /work "${IMAGE}" generate-keys >/dev/null
}

stop_variant() {
    variant="$1"
    name="$(container_name "${variant}")"
    if docker ps -a --format '{{.Names}}' | grep -qx "${name}"; then
        docker rm -f "${name}" >/dev/null
        log "Контейнер ${name} удалён"
    else
        log "Контейнер ${name} не найден"
    fi
    rm -f "${RUN_DIR}/${variant}.pid" "${RUN_DIR}/${variant}.log"
}

status_variant() {
    variant="$1"
    port="$(port_for_variant "${variant}")"
    name="$(container_name "${variant}")"
    echo "--- ${variant} (UDP ${port}) ---"
    if ! docker ps -a --format '{{.Names}}' | grep -qx "${name}"; then
        echo "  контейнер: не создан"
        return 0
    fi
    echo "  контейнер: $(docker inspect -f '{{.State.Status}}' "${name}")"
    echo "  порт в контейнере: $(docker exec "${name}" netstat -lun 2>/dev/null | grep -c ":${port} " || true) совпадение(ий)"
    if command -v nc >/dev/null 2>&1; then
        if nc -z -u -w 2 "${REMOTE}" "$((port + PORT_OFFSET))" 2>/dev/null; then
            echo "  nc -z -u ${REMOTE} $((port + PORT_OFFSET)): ok (порт отвечает)"
        else
            echo "  nc -z -u ${REMOTE} $((port + PORT_OFFSET)): недоступно"
        fi
    fi
    if [ -f "${RUN_DIR}/${variant}.log" ]; then
        # Обновляем файл лога актуальными данными из контейнера
        docker logs "${name}" > "${RUN_DIR}/${variant}.log" 2>&1 || true
        echo "  последние строки лога:"
        tail -n 5 "${RUN_DIR}/${variant}.log" | sed 's/^/    /'
    fi
}

case "${ACTION}" in
    stop)
        if [ -n "${VARIANT}" ]; then
            stop_variant "${VARIANT}"
        else
            for v in userpass static-challenge otp; do stop_variant "${v}"; done
        fi
        ;;
    status)
        if [ -n "${VARIANT}" ]; then
            status_variant "${VARIANT}"
        else
            for v in userpass static-challenge otp; do status_variant "${v}"; done
        fi
        ;;
    run)
        if [ -z "${VARIANT}" ]; then
            echo "Не указан --variant (userpass|static-challenge|otp)" >&2
            exit 2
        fi
        variant="${VARIANT}"
        port="$(port_for_variant "${variant}")"
        name="$(container_name "${variant}")"
        ensure_keys

        # Убираем возможный предыдущий контейнер с тем же именем
        if docker ps -a --format '{{.Names}}' | grep -qx "${name}"; then
            docker rm -f "${name}" >/dev/null
        fi

        log "Запуск ${name}: образ ${IMAGE}, порт ${REMOTE}:$((port + PORT_OFFSET))/udp"
        container_id="$(docker run -d \
            --name "${name}" \
            --cap-add NET_ADMIN \
            --device /dev/net/tun \
            -p "${REMOTE}:$((port + PORT_OFFSET)):${port}/udp" \
            -v "${SCRIPT_DIR}/keys:/etc/openvpn/keys:ro" \
            "${IMAGE}" "${VARIANT}")"
        echo "${container_id}" > "${RUN_DIR}/${variant}.pid"

        # Ждём готовности: сервер пишет "Initialization Sequence Completed"
        #
        # Лог читаем во временный файл, а не через конвейер: grep -q закрывает
        # конвейер сразу после нахождения строки, docker logs в этот момент
        # получает SIGPIPE, и при включённом pipefail (set -euo pipefail)
        # успешная проверка выглядит как ошибка.
        ready=0
        i=0
        while [ "${i}" -lt "${READY_TIMEOUT}" ]; do
            docker logs "${name}" > "${RUN_DIR}/${variant}.log" 2>&1 || true
            if grep -q "Initialization Sequence Completed" "${RUN_DIR}/${variant}.log"; then
                ready=1
                break
            fi
            if ! docker ps --format '{{.Names}}' | grep -qx "${name}"; then
                log "Контейнер завершился, лог:"
                tail -n 30 "${RUN_DIR}/${variant}.log" || true
                exit 1
            fi
            sleep 1
            i=$((i + 1))
        done

        docker logs "${name}" > "${RUN_DIR}/${variant}.log" 2>&1 || true

        if [ "${ready}" -ne 1 ]; then
            log "Сервер не сообщил о готовности за ${READY_TIMEOUT} c"
            tail -n 30 "${RUN_DIR}/${variant}.log" || true
            exit 1
        fi

        listen_count="$(docker exec "${name}" netstat -lun 2>/dev/null | grep -c ":${port} " || true)"
        log "Готово: ${name} слушает UDP ${port} (совпадений в netstat: ${listen_count})"
        log "PID/ID контейнера: ${container_id} (файл ${RUN_DIR}/${variant}.pid)"
        log "Лог: ${RUN_DIR}/${variant}.log"
        ;;
esac
