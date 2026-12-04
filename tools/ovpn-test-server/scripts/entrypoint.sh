#!/bin/sh
# Entrypoint тестового OpenVPN-сервера ZAE.
# Поддерживаемые команды:
#   userpass | static-challenge | otp  — запуск сервера с соответствующим конфигом
#   --version                           — версия openvpn в образе
#   --list-configs                      — список конфигов внутри контейнера
#   generate-keys [DIR]                 — генерация ключей/сертификатов (см. generate-keys.sh)
#   generate-client-profiles [BASE_DIR] — генерация клиентских .ovpn (см. generate-client-profiles.sh)
#   --help                              — эта справка
set -eu

ZAE_OVPN_DIR=${ZAE_OVPN_DIR:-/opt/zae-ovpn}
CONF_DIR=${ZAE_OVPN_CONF_DIR:-/etc/openvpn}

usage() {
    cat <<'EOF'
zae-ovpn-test-server — тестовый OpenVPN-сервер для E2E-проверок клиента ZAE

Использование:
  zae-ovpn-test-server userpass             запуск сервера username/password (UDP 1194)
  zae-ovpn-test-server static-challenge     запуск сервера со static challenge (UDP 1195)
  zae-ovpn-test-server otp                  запуск сервера с dynamic challenge/OTP (UDP 1196)
  zae-ovpn-test-server --version            показать версию openvpn
  zae-ovpn-test-server --list-configs       показать пути к конфигам внутри контейнера
  zae-ovpn-test-server generate-keys [DIR]  сгенерировать ключи (идемпотентно)
  zae-ovpn-test-server generate-client-profiles [BASE_DIR]
                                             сгенерировать клиентские .ovpn профили
EOF
}

case "${1:-}" in
    --version|-v)
        exec openvpn --version
        ;;
    --help|-h)
        usage
        ;;
    --list-configs)
        ls -1 "${CONF_DIR}"/server-*.conf
        ;;
    generate-keys)
        shift
        exec bash "${ZAE_OVPN_DIR}/generate-keys.sh" "${1:-${PWD}/keys}"
        ;;
    generate-client-profiles)
        shift
        exec bash "${ZAE_OVPN_DIR}/generate-client-profiles.sh" "${1:-${PWD}}"
        ;;
    userpass|static-challenge|otp)
        variant=$1
        conf="${CONF_DIR}/server-${variant}.conf"
        if [ ! -f "$conf" ]; then
            echo "Конфиг не найден: $conf" >&2
            exit 2
        fi
        if [ ! -f /etc/openvpn/keys/server.crt ]; then
            echo "ВНИМАНИЕ: не найдены ключи сервера (/etc/openvpn/keys/server.crt)." >&2
            echo "Сгенерируйте их: docker run --rm -v \"\$PWD:/work\" -w /work zae-ovpn-test-server generate-keys" >&2
            exit 3
        fi
        echo "Запуск тестового OpenVPN-сервера: variant=${variant}, config=${conf}"

        # Резолвер запускается отдельным процессом: он должен дождаться
        # туннельного интерфейса, который создаёт openvpn. Если он не
        # стартует, клиент получает адрес DNS, по которому никто не
        # отвечает, и имя не разрешается.
        "${ZAE_OVPN_DIR}/scripts/start-dns.sh" "$conf" &

        # exec, чтобы openvpn был PID 1 и получал сигналы остановки
        exec openvpn --config "$conf"
        ;;
    *)
        usage
        exit 2
        ;;
esac
