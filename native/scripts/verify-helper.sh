#!/usr/bin/env bash
#
# Проверка привилегированного помощника ZAE (macOS).
#
# Часть проверок требует установленного и загруженного помощника, то есть
# прав root: их выполняет пользователь вручную после
# `sudo native/scripts/install-helper.sh`.
#
# Использование:
#   sudo native/scripts/verify-helper.sh
#
# Проверяется:
#   * служба зарегистрирована в launchd;
#   * каталог /var/run/zae недоступен на запись посторонним;
#   * сокет принадлежит разрешённому пользователю и имеет права 600;
#   * после kill -9 служба поднимается заново;
#   * подключение постороннего пользователя отклоняется;
#   * после остановки службы сокет недоступен, а DNS возвращён к исходному.

set -uo pipefail

readonly LABEL="io.github.yokitoki.zae"
readonly RUNTIME_DIR="/var/run/zae"
readonly SOCKET_PATH="${RUNTIME_DIR}/helper.sock"
readonly UID_PATH="${RUNTIME_DIR}/allowed-uid"
readonly LOG_PATH="/var/log/zae-helper.log"

FAILED=0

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

if [ "$(uname -s)" != "Darwin" ]; then
    echo "ОШИБКА: скрипт предназначен только для macOS."
    exit 1
fi

if [ "${EUID}" -ne 0 ]; then
    echo "ОШИБКА: проверка требует прав root. Запустите через sudo."
    exit 1
fi

echo "Проверка службы в launchd"
if launchctl print "system/${LABEL}" >/dev/null 2>&1; then
    check "служба зарегистрирована" yes
else
    check "служба зарегистрирована" no
    echo "Установите помощник: sudo native/scripts/install-helper.sh"
    exit 1
fi

echo "Проверка прав каталога ${RUNTIME_DIR}"
PERMISSIONS="$(ls -ld "${RUNTIME_DIR}" 2>/dev/null || echo "нет каталога")"
echo "    ${PERMISSIONS}"
MODE="${PERMISSIONS:0:10}"
if [ "${MODE:4:3}" != "${MODE:4:3}" ] || [[ "${MODE:4:3}" == *w* || "${MODE:7:3}" == *w* ]]; then
    check "у каталога нет прав на запись для группы и других" no
else
    check "у каталога нет прав на запись для группы и других" yes
fi

echo "Проверка ограничения по идентификатору пользователя"
if [ -f "${UID_PATH}" ]; then
    ALLOWED_UID="$(tr -d '[:space:]' < "${UID_PATH}")"
    check "идентификатор пользователя зафиксирован (${ALLOWED_UID})" yes
else
    ALLOWED_UID=""
    check "идентификатор пользователя зафиксирован" no
fi

echo "Проверка сокета"
if [ -S "${SOCKET_PATH}" ]; then
    check "сокет существует" yes
    SOCKET_OWNER="$(stat -f '%Su' "${SOCKET_PATH}")"
    # %Lp даёт права числом без типа файла: %Sp добавляет префикс типа,
    # и сравнение со строкой "600" не сходилось бы.
    SOCKET_MODE="$(stat -f '%Lp' "${SOCKET_PATH}")"
    echo "    владелец: ${SOCKET_OWNER}, права: ${SOCKET_MODE}"
    if [ -n "${ALLOWED_UID}" ]; then
        EXPECTED_OWNER="$(id -un "${ALLOWED_UID}" 2>/dev/null || echo неизвестен)"
        if [ "${SOCKET_OWNER}" = "${EXPECTED_OWNER}" ]; then
            check "сокет принадлежит разрешённому пользователю" yes
        else
            check "сокет принадлежит разрешённому пользователю" no
        fi
    fi
    if [ "${SOCKET_MODE}" = "600" ]; then
        check "права сокета 600" yes
    else
        check "права сокета 600" no
    fi
else
    check "сокет существует" no
fi

echo "Проверка автоматического перезапуска"
SERVICE_PID="$(launchctl print "system/${LABEL}" 2>/dev/null | grep -m1 'pid = ' | tr -dc '0-9')"
if [ -n "${SERVICE_PID}" ]; then
    check "процесс службы найден (pid=${SERVICE_PID})" yes
    kill -9 "${SERVICE_PID}" 2>/dev/null
    RESTARTED=0
    for _ in $(seq 1 30); do
        sleep 1
        NEW_PID="$(launchctl print "system/${LABEL}" 2>/dev/null | grep -m1 'pid = ' | tr -dc '0-9')"
        if [ -n "${NEW_PID}" ] && [ "${NEW_PID}" != "${SERVICE_PID}" ]; then
            RESTARTED=1
            break
        fi
    done
    if [ "${RESTARTED}" -eq 1 ]; then
        check "служба поднялась заново (pid=${NEW_PID})" yes
    else
        check "служба поднялась заново" no
    fi
else
    check "процесс службы найден" no
fi

echo "Проверка отказа постороннему пользователю"
if [ -n "${ALLOWED_UID}" ] && [ -S "${SOCKET_PATH}" ]; then
    OUTPUT="$(sudo -u nobody "${SOCKET_PATH}" 2>&1 || true)"
    if echo "${OUTPUT}" | grep -q "Permission denied\|Отказано\|not permitted"; then
        check "посторонний пользователь не может подключиться" yes
    else
        check "посторонний пользователь не может подключиться" no
    fi
fi

echo "Проверка восстановления DNS после остановки"
DNS_BEFORE="$(scutil --dns 2>/dev/null | grep -c 'nameserver' || echo 0)"
launchctl bootout "system/${LABEL}" 2>/dev/null
sleep 2
DNS_AFTER="$(scutil --dns 2>/dev/null | grep -c 'nameserver' || echo 0)"
if [ "${DNS_BEFORE}" = "${DNS_AFTER}" ]; then
    check "состав DNS-серверов не изменился (${DNS_BEFORE})" yes
else
    check "состав DNS-серверов не изменился (было ${DNS_BEFORE}, стало ${DNS_AFTER})" no
fi

if [ ! -e "${SOCKET_PATH}" ]; then
    check "сокет удалён после остановки" yes
else
    check "сокет удалён после остановки" no
fi

echo "Журнал службы: ${LOG_PATH}"

if [ "${FAILED}" -eq 0 ]; then
    echo "Все проверки пройдены"
    exit 0
fi
echo "ПРОВАЛЕНО проверок"
exit 1
