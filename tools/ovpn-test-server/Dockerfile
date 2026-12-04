# Тестовый OpenVPN-сервер для E2E-проверок клиента ZAE.
# Собирается локально: docker build -t zae-ovpn-test-server tools/ovpn-test-server
FROM alpine:3.20

# Версии пакетов зафиксированы (alpine v3.20, ветка stable).
# Актуальные версии можно посмотреть так:
#   docker run --rm alpine:3.20 sh -c "apk update && apk policy openvpn openssl python3"
ARG OPENVPN_VERSION=2.6.20-r0
ARG OPENSSL_VERSION=3.3.7-r0
ARG PYTHON3_VERSION=3.12.13-r0
ARG BASH_VERSION=5.2.26-r0
ARG IPROUTE2_VERSION=6.9.0-r0
ARG IPTABLES_VERSION=1.8.10-r3
ARG DNSMASQ_VERSION=2.90-r3

# dnsmasq обязателен: сервер отдаёт клиенту адрес DNS через
# "push dhcp-option DNS", и без резолвера по этому адресу имя не
# разрешается — а значит, невозможно проверить, что DNS действительно
# ходит внутри туннеля и не утекает в обход него.
RUN apk add --no-cache \
        openvpn="${OPENVPN_VERSION}" \
        openssl="${OPENSSL_VERSION}" \
        python3="${PYTHON3_VERSION}" \
        bash="${BASH_VERSION}" \
        iproute2="${IPROUTE2_VERSION}" \
        iptables="${IPTABLES_VERSION}" \
        dnsmasq="${DNSMASQ_VERSION}" \
    && update-ca-certificates 2>/dev/null || true

# Конфиги сервера и auth-хуки
COPY configs/ /etc/openvpn/
# Скрипты проекта (генерация ключей/профилей, entrypoint)
COPY scripts/ /opt/zae-ovpn/scripts/
COPY generate-keys.sh generate-client-profiles.sh run-server.sh /opt/zae-ovpn/
COPY configs/ /opt/zae-ovpn/configs/

# Каталог для ключей: на хосте он монтируется как volume (см. run-server.sh)
RUN mkdir -p /etc/openvpn/keys /opt/zae-ovpn/keys /opt/zae-ovpn/profiles \
    && chmod +x /opt/zae-ovpn/scripts/*.sh /opt/zae-ovpn/*.sh /etc/openvpn/auth/*.sh \
    && chmod 0644 /etc/openvpn/*.conf /etc/openvpn/*.txt

# Лог и статус пишем в stdout (Docker logs), интерактивный ввод не требуется
ENV ZAE_OVPN_DIR=/opt/zae-ovpn
WORKDIR /opt/zae-ovpn

ENTRYPOINT ["/opt/zae-ovpn/scripts/entrypoint.sh"]
CMD ["userpass"]
