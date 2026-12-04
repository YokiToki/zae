#!/bin/sh
# Резолвер для тестового OpenVPN-сервера ZAE.
#
# Сервер отдаёт клиенту адрес DNS через "push dhcp-option DNS". Этот адрес
# принадлежит туннельному интерфейсу самого сервера, поэтому по нему должен
# отвечать резолвер. Без него имя не разрешается, и невозможно проверить,
# что DNS действительно ходит внутри туннеля.
#
# Скрипт:
#   1. берёт адрес DNS из push-опции конфига сервера;
#   2. ждёт, пока этот адрес появится на туннельном интерфейсе (интерфейс
#      создаёт openvpn, поэтому порядок запуска важен);
#   3. запускает dnsmasq на этом адресе с пробросом на системный резолвер
#      контейнера.
#
# Использование:
#   /opt/zae-ovpn/scripts/start-dns.sh /etc/openvpn/server-userpass.conf
set -eu

CONF_PATH="${1:?нужен путь к конфигу сервера}"

# Адрес DNS из push-опции: "push dhcp-option DNS 10.8.0.1".
DNS_ADDRESS=$(sed -n 's/^[[:space:]]*push[[:space:]]*"dhcp-option DNS \([^"]*\)".*/\1/p' "$CONF_PATH" | head -n 1)

if [ -z "$DNS_ADDRESS" ]; then
    echo "zae-ovpn: в конфиге нет push-опции dhcp-option DNS, резолвер не нужен" >&2
    exit 0
fi

# Верхний резолвер: системный из /etc/resolv.conf контейнера. Локальные
# адреса пропускаются, иначе dnsmasq замкнулся бы на сам себя.
UPSTREAM=""
for server in $(awk '/^nameserver/ { print $2 }' /etc/resolv.conf); do
    case "$server" in
        127.*|::1) continue ;;
    esac
    UPSTREAM="${UPSTREAM} --server=${server}"
done

if [ -z "$UPSTREAM" ]; then
    echo "zae-ovpn: в /etc/resolv.conf нет верхнего резолвера, DNS работать не будет" >&2
    exit 1
fi

# Туннельный интерфейс появляется после старта openvpn. Ждём его.
i=0
while [ "$i" -lt 60 ]; do
    if ip -4 addr show 2>/dev/null | grep -q "inet ${DNS_ADDRESS}/"; then
        break
    fi
    sleep 1
    i=$(( i + 1 ))
done

if ! ip -4 addr show 2>/dev/null | grep -q "inet ${DNS_ADDRESS}/"; then
    echo "zae-ovpn: адрес ${DNS_ADDRESS} не появился на интерфейсе, резолвер не запущен" >&2
    exit 1
fi

echo "zae-ovpn: резолвер запущен на ${DNS_ADDRESS}:53, верхний резолвер:${UPSTREAM}"

# --no-resolv: верхние серверы заданы явно. --bind-interfaces: отвечать
# только на туннельном адресе, чтобы не отвечать в локальной сети хоста.
exec dnsmasq \
    --no-daemon \
    --port=53 \
    --listen-address="${DNS_ADDRESS}" \
    --bind-interfaces \
    --no-resolv \
    ${UPSTREAM} \
    --cache-size=1000 \
    --log-facility=-
