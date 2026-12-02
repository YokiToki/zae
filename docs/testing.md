# Тестирование ZAE

Стратегия тестирования, текущее состояние, план по этапам M1–M6 и требования к
CI.

---

## 1. Стратегия

Тесты выстроены пирамидой по стоимости и времени выполнения.

### Уровень 1 — unit-тесты на Kotlin

* Модуль `shared`, набор `commonTest`: доменная логика, разбор и нормализация
  `.ovpn`, правила allowlist на стороне Kotlin, состояния сессий, вычисление
  статистики, форматирование.
* Цель: тесты выполняются на JVM без устройств; команды —
  `./gradlew :shared:desktopTest`, `./gradlew :androidApp:testDebugUnitTest`.

### Уровень 2 — native unit-тесты

* Модуль `native/core`: `ConfigValidator` (разрешённые и запрещённые директивы,
  границы парсинга), `Session` (переходы состояний), `SessionManager`
  (создание, остановка, снимок состояний).
* Команда: `ctest --test-dir native/build/macos-arm64 --output-on-failure`.

### Уровень 3 — интеграционные smoke-тесты

* Нативный smoke-тест `native/core/smoke_test.cpp` — **реализован**:
  создаёт настоящий клиент `openvpn::ClientAPI::OpenVPNClient`, проверяет
  allowlist (`remote`/`dev` разрешены, `up`/`plugin` запрещены), нормализацию
  конфигурации (`ns-cert-type` → `remote-cert-tls`), разбор
  профиля ядром через `eval_config` (включая имя профиля в ответе) и работу
  слоя сессий (`SessionManager`): выдача идентификатора, доступ по нему,
  событие состояния или ошибки, очистка реестра при остановке всех сессий.
* Smoke-тест — обязательный барьер в CI: «зелёная» сборка без работающего
  smoke-теста не означает, что ядро пригодно к использованию.

### Уровень 3а — бенчмарк крипто-бэкенда

* `native/bench/crypto_bench.cpp` — измерение скорости AEAD через
  `openvpn::SSLLib::CryptoAPI::CipherContextAEAD` в CSV-формате:
  `backend,cipher,packet_size,packets,bytes,encrypt_mbps,decrypt_mbps,total_mbps,cpu_seconds`.
* Запускается для обоих бэкендов через отдельные пресеты CMake:
  `macos-arm64` (mbedTLS) и `macos-arm64-openssl` (OpenSSL).
* Бенчмарк проверяет не только скорость, но и корректность: расшифрованные
  данные сравниваются с исходными для каждого шифра.

### Уровень 4 — тесты сценариев отказа

Проверяется поведение при деградации среды:

* обрыв соединения с сервером и восстановление;
* смена сети (Wi-Fi ↔ Ethernet) на Android;
* отзыв VPN пользователем в системных настройках (`onRevoke()`);
* убийство привилегированного помощника и восстановление сетевого состояния;
* «осиротевшие» маршруты и DNS после аварийного завершения;
* битый IPC-запрос, несовместимая версия протокола, превышение лимита
  размера сообщения;
* конфликтующий `push route` и попытка поднять второй full-tunnel на macOS;
* переполнение буфера журнала.

### Уровень 5 — приёмочные (E2E)

* Поднимается тестовый OpenVPN-сервер в Docker-образе с конфигурациями под
  каждый механизм аутентификации (username/password, dynamic OTP, static
  challenge). Образ используется только в CI и локальной разработке, в
  состав приложения не входит.
* Сценарии: полное подключение, передача данных через туннель, проверка
  маршрутов и DNS внутри туннеля, kill switch, защита от утечки DNS, два
  параллельных туннеля на macOS, импорт профиля и сопряжение устройств.

---

## 2. Что реализовано сейчас

| Проверка | Команда | Статус |
|---|---|---|
| Сборка всех Gradle-модулей | `./gradlew build` | ✅ проходит |
| Сборка APK для Android TV | `./gradlew :androidApp:assembleDebug` | ✅ проходит |
| Сборка дистрибутива macOS | `./gradlew :desktopApp:packageDistributionForCurrentOS` | ✅ проходит |
| Сборка нативного слоя macOS arm64 | `cmake --preset macos-arm64 && cmake --build --preset macos-arm64` | ✅ проходит |
| Нативный smoke-тест | `./build/macos-arm64/core/zae_smoke_test` | ✅ проходит (18 проверок) |
| Проверка allowlist директив | в составе smoke-теста | ✅ `up` и `plugin` отклоняются |
| Нормализация `ns-cert-type` | в составе smoke-теста | ✅ заменяется на `remote-cert-tls` |
| Разбор профиля ядром (`eval_config`) | в составе smoke-теста | ✅ без ошибок |
| Слой сессий (`SessionManager`) | в составе smoke-теста | ✅ выдаёт идентификатор, сообщает состояние, чистит реестр |
| Состояние сети macOS | `./build/macos-arm64/helper/zae-helper --network-state` | ✅ маршрут по умолчанию и интерфейсы utun |
| Подключение к тестовому серверу (OTP, crtext) | `tools/ovpn-test-server/tests/e2e-check.sh` | ✅ 25/25 проверок |
| Бенчмарк крипто-бэкендов | `native/build/macos-arm64/bench/zae_crypto_bench` | ✅ измерены mbedTLS и OpenSSL |
| Сборка нативного слоя Android (3 ABI) | `cmake --build --preset android-arm64-v8a` и соседние | ✅ проходит, выравнивание 16 КБ |
| Статическая линковка крипто-библиотек | `otool -L native/build/macos-arm64/helper/zae-helper` | ✅ нет сторонних dylib |
| Проверка выравнивания APK (16 КБ) | `zipalign -c -P 16 4 <apk>` | ✅ проходит на собранном APK |
| Применение DNS на macOS | `native/build/macos-arm64/helper/zae-helper --dns-state` | ✅ адреса берутся из конфигурации сетевого сервиса |
| Механизм DNS на macOS: применение и восстановление | `native/build/macos-arm64/helper/zae-helper --dns-selftest` | ✅ адреса записываются и возвращаются; код 2, если слот DNS занят другим клиентом OpenVPN — проверка неприменима |
| Механизм DNS: запасные резолверы | `native/build/macos-arm64/helper/zae-helper --dns-fallback-test` | ✅ система разрешает имена при недостижимом первом резолвере; код 2 — проверка неприменима |
| Механизм DNS: устойчивость к потере DNS | `sudo native/build/macos-arm64/helper/zae-helper --dns-damage-test` | ✅ рабочий резолвер возвращается; требует прав root; код 2 — проверка неприменима |
| Владение настройками DNS | `native/build/macos-arm64/helper/zae-helper --dns-ownership` | ✅ видно, чьи адреса стоят в системе: `ours`, `reset`, `foreign`; также `conflict` — занят ли слот посторонним клиентом |
| Уступка слота DNS постороннему клиенту | `native/build/macos-arm64/helper/zae-helper --dns-apply 10.8.0.1` | ✅ код 2 и «слот DNS занят другим клиентом OpenVPN», если слот держит посторонний клиент; настройки при этом не меняются |
| Действующие резолверы системы | `native/build/macos-arm64/helper/zae-helper --dns-state` | ✅ строка `effective-servers` — адреса из вывода `scutil --dns` |
| Отсутствие вмешательства без туннеля | `native/build/macos-arm64/helper/zae-helper --dns-idle-check` | ✅ настройки DNS не меняются, чужие ключи целы |
| Служебные ключи других клиентов OpenVPN | `printf 'show Setup:/Network/Service/<uuid>/DNS\n' \| scutil \| grep OpenVPNConnectOrig` | ✅ ключи чужих клиентов не удаляются |
| Запись DNS через динамическое хранилище | `sudo native/build/macos-arm64/helper/zae-helper --dns-store-write 10.8.0.1` | ✅ работает без блокировки SystemConfiguration |
| Два параллельных туннеля, DNS и восстановление на macOS | `sudo tools/ovpn-test-server/tests/macos-parallel-check.sh` | ⚠️ требует прав root |
| Сосуществование с другими клиентами OpenVPN на macOS | `sudo tools/ovpn-test-server/tests/macos-dns-conflict-check.sh` | ⚠️ требует прав root; проверяет уступку слота и сохранность чужих служебных ключей |
| Перенос конфигурации ядра в платформенную форму | `ctest --test-dir native/build/macos-arm64 -R tunnel_config` | ✅ 30 проверок: адреса, маршруты, исключения, DNS, MTU, JSON |
| Жизненный цикл сессии | `ctest --test-dir native/build/macos-arm64 -R session_lifecycle` | ✅ остановка из чужого потока и из подписки, упорядоченная доставка событий, отсутствие утечки дескрипторов |
| Счётчики сессии | в составе теста `session_lifecycle` | ✅ байты, пакеты, длительность; чтение из четырёх потоков |
| Политика переподключения | `./gradlew :shared:desktopTest` | ✅ минимальная пауза, увеличение паузы, предел попыток, сброс после успеха |
| Проверка идентификатора подключившегося | `native/build/macos-arm64/ipc/zae_ipc_test peer-uid-check` | ✅ разрешённый пользователь принят, посторонний отклонён с объяснением причины |
| Сквозной сценарий на macOS | `sudo native/scripts/e2e-macos.sh [профиль.ovpn]` | ✅ 28 проверок, 0 провалено: установка помощника, подключение через защищённый IPC, сведения о туннеле, состояние и трафик, аварийное завершение помощника и восстановление сети, отказ постороннему пользователю, удаление |
| Сведения о поднятом туннеле в IPC | `native/build/macos-arm64/ipc/zae_ipc_test client-sessions` | ✅ имя интерфейса, состояние системного DNS, адреса DNS, адреса и маршруты туннеля, MTU передаются клиенту |
| Предел частоты подключений не мешает клиенту | `native/build/macos-arm64/ipc/zae_ipc_test client-burst` | ✅ серия из 12 подключений подряд принимается целиком при настройках по умолчанию |
| Сведения о туннеле в выводе помощника | `zae-helper --ipc state <сессия> --socket /var/run/zae/helper.sock` | ✅ поля `tunnelInterface`, `tunnelDnsState`, `tunnelDnsServers`, `tunnelAddresses`, `tunnelRoutes`, `tunnelMtu` |
| Установка и удаление помощника | `sudo native/scripts/install-helper.sh` / `--uninstall` | ⚠️ требует прав root; скрипт проверяет права каталога, владельца и права сокета, а после удаления — отсутствие службы и сокета |
| Проверка установленной службы | `sudo native/scripts/verify-helper.sh` | ⚠️ требует прав root; проверяет перезапуск после `kill -9`, отказ постороннему пользователю и восстановление DNS |
| Жизненный цикл VPN-сервиса | `tools/ovpn-test-server/tests/android-service-lifecycle.sh <профиль>` | ✅ foreground-уведомление, тун-интерфейс, смена сети, kill switch с блокировкой трафика, отзыв VPN |
| Обнаружение умершего туннеля | `ZAE_TEST_VARIANT=userpass tools/ovpn-test-server/tests/android-service-lifecycle.sh <профиль>` | ✅ после остановки сервера поднимается заглушка, трафик наружу не проходит, после возврата сервера соединение восстанавливается |
| Токен поколения сессии | в составе теста `session_lifecycle` | ✅ после снятия токена обратный вызов не выполняется; чужое поколение не подходит |
| Кольцевой буфер журнала | в составе теста `session_lifecycle` | ✅ размер буфера ограничен, счётчик потерь растёт, остаются самые новые записи |
| Сквозное подключение на Android (эмулятор) | `tools/ovpn-test-server/tests/android-fd-stress.sh <профиль> 1` | ✅ интерфейс `tun0` с адресом и DNS из push-опций ядра; после отключения интерфейс и маршруты сняты |
| Утечка DNS на Android | подключение через `adb`, затем `adb shell ping -c 1 example.com` | ✅ без VPN имя разрешается, с VPN — не разрешается: запрос уходит на DNS туннеля, системный резолвер не используется |
| Владение дескриптором тун-интерфейса на Android | `tools/ovpn-test-server/tests/android-fd-stress.sh <профиль> 100` | ✅ 100 циклов подключения и отключения: число дескрипторов не растёт, ошибок в журнале нет |

Тестовые наборы Kotlin в `commonTest` пока пусты — наполнение относится к M3
(доменный слой).

---

## 3. План по этапам

### M1 — технический спайк

* **Сравнение производительности OpenSSL и mbedTLS.** ✅ выполнено, результаты
  в разделе 2 и в `openspec/changes/m1-native-feasibility-spike/design.md`.
  Измеряется на AES-128-GCM, AES-256-GCM и ChaCha20-Poly1305:
  * пропускная способность шифрования и расшифрования (Mbit/s);
  * процессорное время на цикл;
  * размер итогового бинарника.
  Выбран mbedTLS 3.6.4 (в 10 раз быстрее 2.28.4 на Apple Silicon за счёт
  крипто-расширений ARMv8); OpenSSL остаётся доступным как альтернатива.
* Сборка ядра под NDK r28 для всех трёх ABI. ✅ выполнено.
* Проверка `socket_protect` на Android. ✅ выполнено (`requireSocketProtect`).
* **DNS на macOS.** ✅ выполнено: штатный механизм ядра (`MacDNS`) на macOS 27
  не работает — система откатывает запись в динамическое хранилище, а при
  разрыве он стирает адреса DNS целиком. ZAE применяет DNS сам, через
  конфигурацию primary-сетевого сервиса (SystemConfiguration): изменение
  вступает в силу сразу, исходные настройки восстанавливаются при разрыве
  сессии и после аварийного завершения. Требование «система не остаётся без
  рабочего DNS» проверяется отдельно: `--dns-fallback-test` (недостижимый
  первый резолвер) и `--dns-damage-test` (адреса удалены полностью).
* Проверка двух параллельных туннелей на macOS — ⚠️ требует запуска
  привилегированного помощника от root (создание `utun` требует root) и
  реального подключения к серверу; перенесено в M2 вместе с
  привилегированным помощником.

### M2 — платформенная интеграция

* **Android:** проверка `protect()` (транспорт не заворачивается в туннель),
  `detachFd()` (дескриптор принадлежит нативному коду, двойного закрытия
  нет), `onRevoke()` (корректная остановка и освобождение ресурсов).
* **Kill switch:** после разрыва соединения исходящий трафик остаётся
  заблокированным (`setBlocking(true)`), туннель не роняется.
* **Защита от утечки DNS:** DNS-запросы не покидают туннель; системный
  резолвер не используется при активном VPN; проверка на full-tunnel и на
  разрыве соединения.
* **Native:** тесты под ASan/UBSan; стресс-прогон 100 циклов
  connect/disconnect с измерением числа открытых дескрипторов и RSS.
* **IPC:** отказ чужому UID, превышение лимитов 256 KiB / 128 KiB,
  несовместимая версия протокола.

### M3 — домен и общий UI

* Unit-тесты доменного слоя в `commonTest`.
* Тесты импорта `.ovpn`: разбор метаданных, allowlist, отказ на запрещённой
  директиве, отказ на невалидном профиле.
* Регрессионный тест: секреты не попадают в журналы и в экспорт.

### M4 — платформенный UX

* UI-тесты платформенных раскладок: Android TV (D-pad, фокус, крупные
  отступы), macOS (мышь, menu bar, компактная плотность, несколько туннелей).
* Сценарии отказа, видимые пользователю: потеря связи, kill switch
  («трафик заблокирован»), отзыв VPN, конфликт маршрутов.

### M5 — сопряжение устройств

* Тесты обмена по протоколу SPIKE2: успешное рукопожатие, перехват кода,
  превышение лимита попыток ввода, отсутствие утечки секрета в логах.
* Тест отзыва устройства: отозванное устройство не может инициировать
  передачу.
* Тест гарантированного выключения временного сервера импорта (успех, ошибка,
  таймаут).
* Передача большого профиля с проверкой целостности.

### M6 — релиз

* Полная релизная матрица: unit, native, санитайзеры, E2E на реальном
  OpenVPN-сервере.
* **24-часовой прогон** (idle и под нагрузкой) с контролем утечек памяти и
  дескрипторов.
* **iperf3** — контроль пропускной способности и стабильности на длинных
  сессиях.
* Аварийные сценарии: kill helper'а, закрытие UI, смена Wi-Fi, sleep/wake,
  порядок отключения туннелей, конфликтующий `push route`, битый IPC-запрос,
  100 циклов connect/disconnect.
* macOS-проверки на реальном устройстве или self-hosted раннере.

---

## 4. Требования к CI

Обязательные проверки (blocking):

1. **Валидация спецификаций** — `openspec validate --all --strict`.
2. **Сборка на `ubuntu-latest`:**
   * `./gradlew :androidApp:assembleDebug`;
   * unit-тесты: `./gradlew :shared:desktopTest :androidApp:testDebugUnitTest`;
   * проверка выравнивания ELF под 16 КБ страницу памяти и
     `zipalign -c -P 16 4` для собранного APK.
3. **Сборка на `macos-15`** (arm64-раннер; `macos-14` был Intel и выведен
   из обращения 2 ноября 2026):
   * `./gradlew :native:buildNativeMacos`;
   * `./gradlew :desktopApp:packageDistributionForCurrentOS`;
   * native-тесты: `ctest --test-dir native/build/macos-arm64 --output-on-failure`
     и прямой запуск `./native/build/macos-arm64/core/zae_smoke_test`.
4. **E2E на `ubuntu-latest`** с Docker-образом тестового OpenVPN-сервера.

Организационные требования:

* все `uses:` в workflow закреплены на конкретных версиях;
* кэширование Gradle через `gradle/actions/setup-gradle`;
* санитайзерные сборки (ASan/UBSan) — отдельная стадия, а не каждый прогон:
  они замедляют тесты в несколько раз;
* тесты, требующие физического устройства или self-hosted раннера, помечаются
  как `skip` с явным указанием причины — «зелёный» статус не должен создавать
  ложного впечатления полного покрытия;
* артефакты сборки (логи тестов, `compile_commands.json`, `.dmg`, APK)
  сохраняются как артефакты CI.

---

## 5. Запуск тестов локально

```bash
# Kotlin
./gradlew :shared:desktopTest
./gradlew :androidApp:testDebugUnitTest

# нативный слой
cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64
ctest --test-dir build/macos-arm64 --output-on-failure

# спецификации
openspec validate --all --strict
```

### Проверка на эмуляторе Android

```bash
# эмулятор и установка
~/Library/Android/sdk/emulator/emulator -avd Television_1080p -no-snapshot &
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
adb shell appops set io.github.yokitoki.zae.tv ACTIVATE_VPN allow

# профиль для эмулятора: хост с точки зрения эмулятора — 10.0.2.2
sed 's/remote 127.0.0.1/remote 10.0.2.2/' \
    tools/ovpn-test-server/profiles/client-userpass.ovpn > /tmp/client-emu.ovpn

# подключение: профиль передаётся прямо в broadcast, потому что файл,
# выложенный через adb, приложению недоступен
adb shell am broadcast --allow-background-activity-starts --user 0 \
    -n io.github.yokitoki.zae.tv/.debug.ZaeDebugReceiver \
    -a io.github.yokitoki.zae.tv.CONNECT \
    --es configBase64 "$(base64 -i /tmp/client-emu.ovpn | tr -d '\n')" \
    --es user zae --es pass zae-test

# состояние тун-интерфейса и журнал
adb shell ip addr show tun0
adb logcat -d -s ZaeVpn:V zae-jni:V
```

Профиль для одноразового challenge (OTP) добавляется параметром
`--es response <код>`; код вычисляется командой из `docs/testing.md` раздела
про тестовый сервер.

Отчёты Gradle: `shared/build/reports/tests/` и
`androidApp/build/reports/tests/`.
