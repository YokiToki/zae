# Тестовый OpenVPN-сервер ZAE

Docker-образ с тестовым OpenVPN-сервером для E2E-проверок клиента ZAE
(Kotlin Multiplatform + нативное ядро OpenVPN 3 Core).

Сервер нужен для задач **4.1–4.2** этапа M1
(`openspec/changes/m1-native-feasibility-spike/tasks.md`): поднять сервер,
подключиться клиентом, проверить состояние и счётчики трафика.

Всё работает только через Docker — Homebrew (и любые пакеты OpenVPN на хосте)
не требуются, поэтому скрипты пригодны для CI.

---

## 1. Что внутри

| Вариант             | Порт (UDP) | Подсеть      | Аутентификация                                |
|---------------------|------------|--------------|-----------------------------------------------|
| `userpass`          | 1194       | 10.8.0.0/24  | username/password                              |
| `static-challenge`  | 1195       | 10.8.1.0/24  | username/password + **статический** challenge   |
| `otp`               | 1196       | 10.8.2.0/24  | username/password + **динамический** challenge (OTP, TOTP) |

Три варианта работают одновременно (у каждого свой порт и своя подсеть).

### Структура каталога

```
tools/ovpn-test-server/
├── Dockerfile                       образ (alpine:3.20 + openvpn 2.6.20)
├── README.md                        этот файл
├── generate-keys.sh                 генерация CA/сертификатов/ключей (идемпотентно)
├── generate-client-profiles.sh      генерация клиентских .ovpn профилей
├── run-server.sh                    запуск/остановка/статус сервера в Docker
├── configs/                         конфиги сервера и клиентские шаблоны
│   ├── server-userpass.conf
│   ├── server-static-challenge.conf
│   ├── server-otp.conf
│   ├── users.txt                    логин/пароль (2 строки, формат OpenVPN)
│   ├── static-challenge.txt         ожидаемый ответ на статический challenge
│   ├── auth/                        auth-хуки OpenVPN (auth-user-pass-verify, client-crresponse)
│   │   ├── auth-common.sh
│   │   ├── userpass-verify.sh
│   │   ├── static-challenge-verify.sh
│   │   ├── otp-verify.sh
│   │   └── totp.py                  расчёт TOTP (RFC 6238), только stdlib
│   └── client/                      шаблоны клиентских профилей
│       ├── client-userpass.ovpn.tmpl
│       ├── client-static-challenge.ovpn.tmpl
│       └── client-otp.ovpn.tmpl
├── scripts/entrypoint.sh            точка входа образа
│   └── start-dns.sh                 резолвер на адресе туннеля (dnsmasq)
├── tests/                           вспомогательное (проверка, тест-клиент)
│   ├── crtext-client.py             клиент, умеющий отвечать на challenge (crtext)
│   └── e2e-check.sh                 автоматическая проверка всех вариантов
├── keys/                            ← генерируется: CA, сертификаты, tls-crypt, otp.txt
└── profiles/                        ← генерируется: client-*.ovpn
```

---

## 2. Сборка образа

```bash
docker build -t zae-ovpn-test-server tools/ovpn-test-server
```

В образе (версии apk зафиксированы в `Dockerfile`):

| Пакет      | Версия      |
|------------|-------------|
| `openvpn`  | 2.6.20-r0   |
| `openssl`  | 3.3.7-r0    |
| `python3`  | 3.12.13-r0  |
| `bash`     | 5.2.26-r0   |
| `iproute2` | 6.9.0-r0    |
| `iptables` | 1.8.10-r3   |
| `dnsmasq`  | 2.90-r3     |

Если alpine обновит эти версии, поправьте `ARG` в `Dockerfile` (актуальные
версии: `docker run --rm alpine:3.20 sh -c "apk update && apk policy openvpn"`).

Проверка образа:

```bash
docker run --rm zae-ovpn-test-server --version         # версия OpenVPN
docker run --rm zae-ovpn-test-server --list-configs    # пути к конфигам внутри контейнера
```

---

## 3. Генерация ключей и клиентских профилей

Ключи и профили — генерируемые артефакты, в репозиторий не коммитятся.

```bash
cd tools/ovpn-test-server

# Вариант 1: через Docker (рекомендуется, работает везде)
docker run --rm -v "$PWD:/work" -w /work zae-ovpn-test-server generate-keys
docker run --rm -v "$PWD:/work" -w /work zae-ovpn-test-server generate-client-profiles

# Вариант 2: локально (нужны openssl и openvpn в PATH)
./generate-keys.sh
./generate-client-profiles.sh
```

`generate-keys.sh` **идемпотентен**: уже существующие файлы не перегенерируются,
поэтому повторный запуск безопасен. Создаётся:

| Файл             | Назначение                                                        |
|------------------|-------------------------------------------------------------------|
| `ca.crt`/`ca.key`| статический CA (RSA 2048, 10 лет)                                  |
| `server.crt/key` | сертификат сервера (`serverAuth`, SAN: localhost, 127.0.0.1)        |
| `client.crt/key` | сертификат клиента (`clientAuth`)                                   |
| `dh.pem`         | DH-параметры 2048 бит (для CBC-шифров в режиме fallback)            |
| `tls-crypt.key`  | статический ключ шифрования control-канала                          |
| `otp.txt`        | секрет TOTP для варианта `otp` (генерируется один раз)              |

`generate-client-profiles.sh` собирает из шаблонов `configs/client/*.ovpn.tmpl`
готовые профили в `profiles/`: ключи (CA, клиентский сертификат и ключ,
`tls-crypt`) встроены в файл, адрес — `127.0.0.1`, порты — из таблицы выше.

> Если `openvpn` нет в PATH, `generate-keys.sh` генерирует `tls-crypt.key`
> напрямую через `openssl` (формат совместим с `openvpn --genkey secret`).

---

## 4. Запуск сервера

```bash
cd tools/ovpn-test-server

./run-server.sh --variant userpass          # UDP 1194
./run-server.sh --variant static-challenge  # UDP 1195
./run-server.sh --variant otp               # UDP 1196

./run-server.sh --status                    # статус всех вариантов
./run-server.sh --status --variant otp      # статус одного варианта
./run-server.sh --stop                      # остановить все
./run-server.sh --stop --variant otp        # остановить один
```

Скрипт:

* поднимает контейнер `zae-ovpn-test-server-<variant>` с `--cap-add NET_ADMIN`
  и `--device /dev/net/tun` (нужны для `dev tun`);
* пробрасывает порт на `127.0.0.1` (изменить: `ZAE_OVPN_REMOTE`);
* монтирует `keys/` в `/etc/openvpn/keys:ro`;
* ждёт готовности (строка `Initialization Sequence Completed` в логе и сокет
  в `netstat` контейнера);
* пишет ID контейнера в `.run/<variant>.pid` и лог в `.run/<variant>.log`.

Переменные окружения: `ZAE_OVPN_IMAGE` (имя образа), `ZAE_OVPN_REMOTE`
(адрес пробрасывания), `ZAE_OVPN_READY_TIMEOUT` (таймаут готовности, с).

Запуск вручную (без `run-server.sh`):

```bash
docker run -d --name zae-ovpn --cap-add NET_ADMIN --device /dev/net/tun \
    -p 127.0.0.1:1194:1194/udp \
    -v "$PWD/keys:/etc/openvpn/keys:ro" \
    zae-ovpn-test-server userpass
docker logs -f zae-ovpn
```

---

## 5. Учётные данные

| Что                                   | Значение                                  |
|---------------------------------------|-------------------------------------------|
| Логин / пароль (все варианты)        | `zae` / `zae-test`                        |
| Файл пользователей                    | `configs/users.txt` (2 строки: логин, пароль) |
| Ответ на статический challenge        | `zae-static-response` (`configs/static-challenge.txt`) |
| Секрет OTP                            | `keys/otp.txt` (генерируется при создании ключей) |
| Текущий OTP-код                       | `python3 configs/auth/totp.py current "$(cat keys/otp.txt)"` |

---

## 6. Подключение

### Обычный OpenVPN-клиент

```bash
cd tools/ovpn-test-server
openvpn --config profiles/client-userpass.ovpn
# логин: zae, пароль: zae-test
```

### Проверка вручную через тест-клиент

Тест-клиент `tests/crtext-client.py` поднимает OpenVPN с management-интерфейсом
и умеет отвечать на текстовый challenge:

```bash
# вариант userpass
docker run --rm --network host --cap-add NET_ADMIN --device /dev/net/tun \
    -v "$PWD:/work" -w /work --entrypoint sh zae-ovpn-test-server -c '
      printf "zae\nzae-test\n" > /tmp/creds.txt
      python3 /work/tests/crtext-client.py --profile /work/profiles/client-userpass.ovpn \
          --creds /tmp/creds.txt'

# вариант static-challenge
docker run --rm --network host --cap-add NET_ADMIN --device /dev/net/tun \
    -v "$PWD:/work" -w /work --entrypoint sh zae-ovpn-test-server -c '
      printf "zae\nzae-test\n" > /tmp/creds.txt
      python3 /work/tests/crtext-client.py --profile /work/profiles/client-static-challenge.ovpn \
          --creds /tmp/creds.txt --answer "$(cat /work/configs/static-challenge.txt)"'

# вариант otp
docker run --rm --network host --cap-add NET_ADMIN --device /dev/net/tun \
    -v "$PWD:/work" -w /work --entrypoint sh zae-ovpn-test-server -c '
      printf "zae\nzae-test\n" > /tmp/creds.txt
      CODE=$(python3 /work/configs/auth/totp.py current "$(cat /work/keys/otp.txt)")
      python3 /work/tests/crtext-client.py --profile /work/profiles/client-otp.ovpn \
          --creds /tmp/creds.txt --answer "$CODE"'
```

`--network host` нужен, чтобы контейнер клиента видел `127.0.0.1`, где
опубликованы порты сервера.

### Автоматическая проверка всех вариантов

```bash
cd tools/ovpn-test-server
./tests/e2e-check.sh
```

Скрипт проверяет образ, конфиги, генерацию ключей/профилей, запуск трёх
серверов, `nc -z` по каждому порту, подключение клиентом по каждому профилю,
наличие `AUTH_PENDING`/`INFO_PRE,CR_TEXT:` в логе сервера и отказ при неверном
пароле/OTP. Печатает сводку и завершается с кодом 0, если всё хорошо.

---

## 7. DNS туннеля

Сервер отдаёт клиенту адрес DNS через `push "dhcp-option DNS 10.8.x.1"`.
Этот адрес принадлежит туннельному интерфейсу самого сервера, поэтому по
нему должен отвечать резолвер. Его запускает `scripts/start-dns.sh`:
скрипт берёт адрес из push-опции конфига, дожидается появления туннельного
интерфейса (его создаёт `openvpn`) и поднимает `dnsmasq` на этом адресе с
пробросом на системный резолвер контейнера.

| Вариант            | Адрес DNS |
|--------------------|-----------|
| `userpass`         | 10.8.0.1  |
| `static-challenge` | 10.8.1.1  |
| `otp`              | 10.8.2.1  |

Без резолвера имя не разрешается: клиент получает адрес, по которому никто
не отвечает. Из-за этого невозможно проверить, что DNS действительно ходит
внутри туннеля, — при отвечающем системном резолвере имя разрешилось бы в
обход туннеля, и одно от другого не отличить.

Проверка:

```bash
# резолвер слушает на адресе туннеля
docker exec zae-ovpn-test-server-userpass netstat -lnu | grep ':53 '

# в журнале контейнера
docker logs zae-ovpn-test-server-userpass | grep 'резолвер запущен'
```

---

## 8. Параллельные прогоны

Сервер можно поднять несколько раз одновременно — с разными именами
контейнеров и портами. Это нужно, чтобы прогон длительной проверки не
прерывался из-за прогона автоматических проверок.

| Переменная            | Назначение                                            | По умолчанию            |
|------------------------|-------------------------------------------------------|-------------------------|
| `ZAE_OVPN_IMAGE`       | образ, из которого запускается сервер                | `zae-ovpn-test-server`  |
| `ZAE_OVPN_PREFIX`      | префикс имён контейнеров                              | `zae-ovpn-test-server`  |
| `ZAE_OVPN_PORT_OFFSET` | сдвиг портов                                          | `0`                     |
| `ZAE_OVPN_REMOTE`      | адрес, на который пробрасывается порт                 | `127.0.0.1`             |

Сдвиг портов меняет порт на стороне хоста; внутри контейнера порт остаётся
своим, а в клиентских профилях указывается уже сдвинутый порт.

Проверка `tests/e2e-check.sh` использует отдельные значения: префикс
`zae-ovpn-e2e` и сдвиг портов 100. Без этого она занимала бы порты и
имена сервера, который уже работает, и обрывала бы его сессию.

```bash
# вторая копия сервера рядом с работающей
ZAE_OVPN_PREFIX=zae-ovpn-copy ZAE_OVPN_PORT_OFFSET=100 \
    ./run-server.sh --variant userpass
```

---

## 9. Как реализованы варианты аутентификации

OpenVPN 2.x не умеет проверять логин/пароль по файлу на стороне сервера
(директива `auth-user-pass` — только клиентская), поэтому во всех трёх
вариантах используется серверный хук `auth-user-pass-verify <скрипт> via-file`.
Скрипту передаётся временный файл: 1-я строка — логин, 2-я — пароль.

### Вариант `userpass`

```
auth-user-pass-verify /etc/openvpn/auth/userpass-verify.sh via-file
```

Скрипт сверяет логин/пароль с `configs/users.txt` и возвращает 0 (ок) или 1
(отказ, клиенту показывается текст `Invalid username or password`).

### Вариант `static-challenge` и `otp` (динамический challenge)

```
auth-user-pass-verify /etc/openvpn/auth/{static-challenge,otp}-verify.sh via-file
client-crresponse        /etc/openvpn/auth/{static-challenge,otp}-verify.sh
```

Используется механизм **auth-pending / crtext** из OpenVPN 2.5+:

1. клиент присылает логин/пароль;
2. скрипт `user-pass-verify` проверяет их и, если всё верно, пишет в
   `auth_pending_file` запрос дополнительной аутентификации:
   `<timeout>\ncrtext\nCR_TEXT:E,R:<текст challenge>` и завершается с кодом 2
   (аутентификация отложена);
3. **сервер отправляет клиенту challenge** — в логе сервера это видно как
   `SENT CONTROL [zae-test-client]: 'AUTH_PENDING,timeout 60'` и
   `SENT CONTROL [zae-test-client]: 'INFO_PRE,CR_TEXT:E,R:Enter OTP code'`;
4. клиент отвечает текстом (в OpenVPN 2.6 — командой management-интерфейса
   `cr-response <base64>`, в OpenVPN 3 Core — обработчиком `crtext`);
5. сервер запускает хук `client-crresponse`, который проверяет ответ:
   * `static-challenge` — сверяет с `configs/static-challenge.txt`
     (фиксированная строка `zae-static-response`);
   * `otp` — сверяет с текущим TOTP-кодом из `keys/otp.txt`
     (RFC 6238, HMAC-SHA1, окно ±1 интервал по 30 с);
   результат пишется в `auth_control_file` (1 — принято, 0 — отклонено).

Клиент объявляет поддержку текстового challenge директивой
`setenv IV_SSO crtext` (она есть в профилях `static-challenge` и `otp`).

**Fallback для клиентов без поддержки `crtext`:** если клиент передаёт
ответ на challenge прямо паролем (OTP-код или `zae-static-response`),
скрипт принимает его без challenge. Это позволяет, например, вручную
проверить вариант `otp` обычным клиентом OpenVPN.

Проверка, что challenge действительно запрашивается (факт, а не предположение):
см. `tests/e2e-check.sh`, раздел «Проверка логов сервера» — в логе сервера
присутствует `INFO_PRE,CR_TEXT:`.

---

## 10. Типовые проблемы

**`Failed to truncate status file: Invalid argument (errno=22)`**
Безобидное предупреждение: `status /dev/stdout` нельзя обрезать (stdout — pipe).
Содержимое status-файла при этом выводится в stdout, как и требуется.

**`Options error: You must define DH file (--dh)`**
В конфигах сервера явно заданы `dh /etc/openvpn/keys/dh.pem` и
`data-ciphers AES-256-GCM:AES-128-GCM:CHACHA20-POLY1305`. Если `dh.pem`
нет — перегенерируйте ключи (`generate-keys.sh`).

**`Options error: You must define key file (--secret)` при `--test-crypto`**
Ожидаемо: `--test-crypto` предназначен для клиентских конфигов с `--secret`
и неприменим к серверным конфигам с `tls-crypt`. Валидность конфигов
проверяется по логу запуска (ошибок нет) и реальным подключением.

**`NOTE: starting with OpenVPN 2.1, '--script-security 2' or higher is required`**
Без `script-security 2` в конфиге auth-скрипты не запускаются и авторизация
всегда падает. Директива уже прописана во всех трёх конфигах.

**`Cannot pre-load keyfile (/etc/openvpn/keys/server.crt)`**
Не смонтирован каталог `keys/`. Сделайте `docker run ... -v "$PWD/keys:/etc/openvpn/keys:ro"`.

**`TUN/TAP device tun0 opened` не появляется / `Cannot open TUN/TAP dev tun0`**
Контейнер запущен без `--device /dev/net/tun` и `--cap-add NET_ADMIN`.
`run-server.sh` делает это автоматически.

**Клиент подключается, но зависает в состоянии `AUTH_PENDING`**
Клиент не умеет отвечать на текстовый challenge (`crtext`). Варианты:
использовать клиент с поддержкой `crtext` (OpenVPN 2.6 с management-интерфейсом
или OpenVPN 3 Core) либо передать ответ прямо паролем (fallback, см. раздел 9).

**`AUTH_FAILED` вместо challenge**
Проверьте лог сервера: `docker logs zae-ovpn-test-server-<variant> | tail -50`.
Скрипт пишет в лог причину отказа (`Отказ: Invalid username or password`,
`OTP отклонён`).

**`OTP отклонён` при верном коде**
Проверьте, что секрет в `keys/otp.txt` совпадает с тем, которым считает код
клиент, и что не истёкло окно 30 секунд (TOTP-код действует 30 с, сервер
принимает ±1 интервал).

**Порт занят**
`lsof -nP -iUDP:1194` — измените порт в `configs/server-*.conf` и в шаблонах
клиентских профилей (`configs/client/*.ovpn.tmpl`).

**Тест-клиент в контейнере не видит сервер**
Используйте `--network host` (как в примерах раздела 6) либо пробросьте порт
на `0.0.0.0` и подключайтесь по имени Docker-хоста.

---

## 11. Ограничения

* Только IPv4 (подсети 10.8.0.0/24, 10.8.1.0/24, 10.8.2.0/24).
* В контейнере нет NAT (`iptables` установлен, но правила не настраиваются):
  клиент видит подсеть сервера, но не выходит в интернет через туннель.
  Для E2E-проверок состояния и счётчиков трафика этого достаточно.
  Исключение — DNS: резолвер на адресе туннеля пробрасывает запросы на
  системный резолвер контейнера, поэтому имена разрешаются. ICMP через
  туннель не проходит.
* Ключи и `otp.txt` — тестовые, лежат в рабочем каталоге и не коммитятся.
* Сервер слушает только UDP.
