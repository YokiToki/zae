# Сборка ZAE

Инструкции по сборке проекта: Gradle-модули, нативный слой, варианты
крипто-backend, тесты, установка привилегированного помощника и типичные
проблемы.

---

## 1. Требования

| Компонент | Версия / требование | Примечание |
|---|---|---|
| JDK | 17 | используется `jvmToolchain(17)` |
| Gradle | 9.7.0 | только через wrapper `./gradlew` |
| Kotlin | 2.4.21 | version catalog |
| Compose Multiplatform | 1.12.2 | version catalog |
| Android Gradle Plugin | 9.3.1 | version catalog |
| CMake | ≥ 3.25 | пресеты используют schema `version 6` (в `CMakePresets.json` `cmakeMinimumRequired` — 3.22) |
| Ninja | необязателен | генератор по умолчанию — `Unix Makefiles`; пресеты генератор не переопределяют |
| Xcode Command Line Tools | актуальные | нужен `xcrun`, `clang` и SDK macOS |
| Android SDK | API 37 | `compileSdk`/`targetSdk` 37 |
| Android NDK | **r28** | `minSdk` 28; r28 нужен для выравнивания под 16 КБ страницу памяти |

Инициализация подмодуля с ядром (обязательно):

```bash
git submodule update --init --recursive
ls native/openvpn3/CMakeLists.txt   # файл должен существовать
```

---

## 2. Сборка Gradle-модулей

Модули проекта: `shared`, `androidApp`, `desktopApp`, `native`.

```bash
./gradlew build                                    # все модули
./gradlew :androidApp:assembleDebug               # APK для Android TV
./gradlew :desktopApp:packageDistributionForCurrentOS   # .app/.dmg для macOS
./gradlew :native:buildNativeMacos                 # нативный слой macOS arm64
```

Диагностические команды:

```bash
./gradlew projects                     # список модулей
./gradlew :androidApp:dependencies     # дерево зависимостей Android-модуля
./gradlew tasks --group native         # задачи нативной сборки
```

Модуль `native` не содержит JVM-кода: он оркестрирует нативную сборку через
CMake-пресеты. Gradle — оркестратор, CMake — единственный источник правды.

---

## 3. Сборка нативного слоя по пресетам

Все команды выполняются из каталога `native/`:

```bash
cd native
cmake --list-presets          # доступные пресеты
```

### 3.1. Пресеты

| Пресет | Платформа | Архитектура | Крипто-backend |
|---|---|---|---|
| `macos-arm64` | macOS 13+ | arm64 (Apple Silicon) | mbedTLS 3.6.4 |
| `macos-arm64-openssl` | macOS 13+ | arm64 | системный OpenSSL |
| `android-arm64-v8a` | Android | arm64-v8a | mbedTLS 3.6.4 |
| `android-armeabi-v7a` | Android | armeabi-v7a | mbedTLS 3.6.4 |
| `android-x86_64` | Android | x86_64 (эмулятор) | mbedTLS 3.6.4 |

### 3.2. macOS (Apple Silicon)

```bash
cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64
```

Результаты сборки:

```
native/build/macos-arm64/core/libzae_core.a
native/build/macos-arm64/core/libzae_openvpn3_static.a
native/build/macos-arm64/core/zae_smoke_test
native/build/macos-arm64/helper/zae-helper
```

### 3.3. Android

Android-сборка нативного слоя выполняется пресетами `android-*`. В
`androidApp/build.gradle.kts` пока нет блока `externalNativeBuild`, поэтому AGP
не подключает нативные библиотеки к APK автоматически; toolchain-файл
`native/cmake/toolchains/android.cmake` подключается самим пресетом. Для
ручной сборки отдельного ABI:

```bash
export ANDROID_NDK="$HOME/Library/Android/sdk/ndk/28.1.13356709"
cd native
cmake --preset android-arm64-v8a -DANDROID_NDK="$ANDROID_NDK"
cmake --build --preset android-arm64-v8a
```

Переменные окружения, важные для Android-сборки:

| Переменная | Назначение |
|---|---|
| `ANDROID_NDK` | путь к NDK r28; **обязательна**, иначе конфигурация прерывается с ошибкой |
| `ANDROID_PLATFORM` | минимальный уровень API, по умолчанию `android-28` (задаётся в toolchain-файле) |
| `ANDROID_ABI` | целевая ABI, задаётся пресетом (`arm64-v8a`, `armeabi-v7a`, `x86_64`) |
| `ANDROID_STL` | реализация STL, по умолчанию `c++_shared` |

Путь к SDK можно зафиксировать в `local.properties` (`sdk.dir=...`), но для
CMake-пресетов `ANDROID_NDK` должна быть доступна в окружении или передана
через `-DANDROID_NDK=<path>`.

### 3.4. Зависимости нативного слоя

Зависимости подтягиваются через `FetchContent` с зафиксированными URL и SHA256
(`native/deps/versions.cmake`) и не требуют установки системных пакетов:

| Зависимость | Версия | Лицензия |
|---|---|---|
| asio | 1.24.0 | Boost Software License 1.0 |
| lz4 | 1.8.3 | BSD-2-Clause (файлы каталога `lib/`; остальные файлы — GPL-2.0) |
| mbedTLS | 3.6.4 | Apache-2.0 |
| jsoncpp | 1.9.6 | Public Domain / MIT |
| xxHash | 0.8.0 | BSD-2-Clause |

Каталог с исходниками зависимостей: `native/build/<preset>/_deps/`.

---

## 4. OpenSSL вместо mbedTLS

По умолчанию используется mbedTLS (`USE_MBEDTLS=ON`), чтобы не зависеть от
системных пакетов. Альтернативный пресет:

```bash
cd native
cmake --preset macos-arm64-openssl
cmake --build --preset macos-arm64-openssl
```

**Требование:** OpenSSL должен быть установлен в системе (Homebrew, MacPorts
или официальный пакет) — CMake не скачивает его сам. Проверьте, что `openssl`
виден в `PATH` и что `pkg-config --modversion openssl` возвращает версию.

Одновременное включение обоих бэкендов запрещено: конфигурация прерывается с
ошибкой `Use only one crypto backend`.

Результаты сравнения (macOS, Apple Silicon, пакет 1500 байт, 200 000 пакетов):

| Шифр | mbedTLS 3.6.4 | OpenSSL 3.6.3 |
|---|---|---|
| AES-128-GCM | 22.0 / 24.5 Гбит/с | 45.5 / 60.7 Гбит/с |
| AES-256-GCM | 22.8 / 23.3 Гбит/с | 53.1 / 54.5 Гбит/с |
| ChaCha20-Poly1305 | 5.0 / 5.1 Гбит/с | 11.4 / 11.4 Гбит/с |

(шифрование / расшифрование). По умолчанию выбран **mbedTLS**: на Apple Silicon
версия 3.6.4 задействует крипто-расширения ARMv8 и потому примерно в 10 раз
быстрее закреплённой upstream версии 2.28.4, не требует системных пакетов и
собирается статически. OpenSSL остаётся доступен как альтернатива — она
быстрее, но тянет системные библиотеки, что неудобно для распространения
приложения.

Подробности — в [`testing.md`](testing.md) и в артефактах M1
(`openspec/changes/m1-native-feasibility-spike/design.md`).

---

## 5. Тесты нативного слоя

```bash
cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64

# полный прогон через CTest
ctest --test-dir build/macos-arm64 --output-on-failure

# или напрямую
./build/macos-arm64/core/zae_smoke_test
```

Ожидаемый вывод smoke-теста (14 проверок): директивы `remote` и `dev`
разрешены, `up` и `plugin` запрещены, образец профиля проходит валидацию,
профиль с директивой `up` отклоняется, ядро разбирает профиль без ошибок и
возвращает имя профиля; слой сессий выдаёт идентификатор, доступен по нему,
сообщает состояние и очищает реестр при остановке; некорректный профиль
приводит к событию ошибки; итог — `Все проверки пройдены`.

Kotlin-тесты:

```bash
./gradlew :shared:desktopTest
./gradlew :androidApp:testDebugUnitTest
```

---

## 6. Установка привилегированного помощника macOS

> Установка выполняется скриптом `native/scripts/install-helper.sh`
> (запускается с правами администратора). Ручная установка описана ниже —
> она нужна при отладке и при проверке прав и путей.

Целевые пути:

| Путь | Назначение |
|---|---|
| `/Library/PrivilegedHelperTools/zae-helper` | исполняемый файл помощника |
| `/Library/LaunchDaemons/io.github.yokitoki.zae.plist` | конфигурация LaunchDaemon |
| `/var/run/zae/helper.sock` | IPC-сокет, права `0660` |

Штатная установка:

```bash
sudo native/scripts/install-helper.sh              # сборка и установка
sudo native/scripts/install-helper.sh --no-build   # только установка
sudo native/scripts/install-helper.sh --status     # состояние службы
sudo native/scripts/install-helper.sh --uninstall  # удаление
```

Ручная установка (для разработки):

```bash
sudo mkdir -p /var/run/zae
sudo cp native/build/macos-arm64/helper/zae-helper /Library/PrivilegedHelperTools/
sudo chown root:wheel /Library/PrivilegedHelperTools/zae-helper
sudo chmod 755 /Library/PrivilegedHelperTools/zae-helper
# plist устанавливается из репозитория:
sudo cp native/helper/io.github.yokitoki.zae.plist /Library/LaunchDaemons/
sudo chown root:wheel /Library/LaunchDaemons/io.github.yokitoki.zae.plist
sudo chmod 644 /Library/LaunchDaemons/io.github.yokitoki.zae.plist
sudo launchctl bootstrap system /Library/LaunchDaemons/io.github.yokitoki.zae.plist
```

Проверка состояния и удаление:

```bash
sudo launchctl print system/io.github.yokitoki.zae
ls -l /var/run/zae/helper.sock

sudo launchctl bootout system/io.github.yokitoki.zae
sudo rm -f /Library/LaunchDaemons/io.github.yokitoki.zae.plist
sudo rm -f /Library/PrivilegedHelperTools/zae-helper
```

Проверка конфигурации `.ovpn` без запуска службы:

```bash
./native/build/macos-arm64/helper/zae-helper --check-config profile.ovpn
./native/build/macos-arm64/helper/zae-helper --allowed-directives
```

Текущее состояние сетевого стека (маршрут по умолчанию, активные
интерфейсы `utun`, признак активного full-tunnel):

```bash
./native/build/macos-arm64/helper/zae-helper --network-state
```

Подъём туннеля напрямую из помощника (нужны права root, ядро само создаёт
интерфейс `utun` и настраивает маршруты и DNS). Можно указать несколько
профилей — второй full-tunnel будет отклонён с понятным сообщением:

```bash
sudo ./native/build/macos-arm64/helper/zae-helper --connect profile.ovpn
sudo ./native/build/macos-arm64/helper/zae-helper --connect a.ovpn b.ovpn
```

Учётные данные и ответ на динамический challenge передаются флагами:

```bash
# логин и пароль
sudo ./native/build/macos-arm64/helper/zae-helper --connect profile.ovpn \
    --user zae --pass zae-test

# ответ на текстовый challenge (например, одноразовый код OTP)
sudo ./native/build/macos-arm64/helper/zae-helper --connect profile.ovpn \
    --user zae --pass zae-test --response 123456
```

| Флаг | Назначение |
|---|---|
| `--user <логин>` | имя пользователя для `auth-user-pass` |
| `--pass <пароль>` | пароль для `auth-user-pass` |
| `--response <текст>` | ответ на динамический challenge (`crtext`), например OTP |

Механизм `crtext` требует, чтобы клиент объявил поддержку `IV_SSO=crtext`.
Ядро OpenVPN 3 Core не разбирает директиву `setenv`, поэтому клиент
устанавливает `IV_SSO=crtext` программно (см. `detectSsoMethods` в
`native/core/session.cpp`). Сервер присылает challenge в управляющем сообщении
`INFO_PRE,CR_TEXT:E,R:<текст>`; для его обработки ядру обязательно нужен флаг
`Config::info = true` — иначе сообщение молча игнорируется.

Завершение — `Ctrl-C`: помощник останавливает сессии и печатает состояние
сети после отключения, чтобы убедиться, что маршруты и DNS сняты.

### Состояние DNS на macOS

Штатный механизм ядра (`MacDNS`) отключён патчем: он работает в общем с
другими клиентами OpenVPN пространстве имён и стирает системный DNS при
разрыве. ZAE применяет DNS само — записью в зону
`Setup:/Network/Service/<uuid>/DNS` динамического хранилища с уведомлением
`Setup:/Network/Global/IPv4` (без уведомления система не применяет записанные
адреса).

Если слот DNS держит посторонний клиент OpenVPN (признак — служебные ключи
`OpenVPNConnectOrig*`), ZAE уступает слот и ничего не пишет: туннель
работает, а имена разрешает системный резолвер.

Текущие адреса DNS в конфигурации сервиса:

```bash
./native/build/macos-arm64/helper/zae-helper --dns-state
```

Проверка, кто управляет слотом DNS, и не конфликтует ли ZAE с посторонними
клиентами:

```bash
./native/build/macos-arm64/helper/zae-helper --dns-ownership
./native/build/macos-arm64/helper/zae-helper --dns-idle-check
```

Живая проверка сосуществования с другими клиентами OpenVPN (нужны права
root):

```bash
sudo ./tools/ovpn-test-server/tests/macos-dns-conflict-check.sh
```

Возврат системного DNS к исходному состоянию после аварийного завершения
процесса (в рабочем режиме это делает launchd при перезапуске помощника):

```bash
sudo ./native/build/macos-arm64/helper/zae-helper --restore-dns
```

Живая проверка двух параллельных туннелей, раздельного DNS и восстановления
настроек (нужны права root):

```bash
sudo ./tools/ovpn-test-server/tests/macos-parallel-check.sh
```

### 6.1. Бенчмарк крипто-бэкенда

Сравнение mbedTLS и OpenSSL по скорости AEAD (для выбора бэкенда по
умолчанию):

```bash
# mbedTLS (бэкенд по умолчанию)
cmake --preset macos-arm64
cmake --build --preset macos-arm64 --target zae_crypto_bench
./native/build/macos-arm64/bench/zae_crypto_bench --packets 200000

# OpenSSL
cmake --preset macos-arm64-openssl
cmake --build --preset macos-arm64-openssl --target zae_crypto_bench
./native/build/macos-arm64-openssl/bench/zae_crypto_bench --packets 200000
```

Выводится CSV: `backend,cipher,packet_size,packets,bytes,encrypt_mbps,decrypt_mbps,total_mbps,cpu_seconds`.
Полезные ключи: `--packets <N>` (число пакетов), `--size <байт>` (размер пакета),
`--help`.

---

## 7. Часто встречающиеся проблемы

### 7.1. `jsoncpp` не собирается: ошибки `-Werror=conversion`

**Симптом.** Ошибки компиляции в `jsoncpp` вида «conversion from … may change
the sign of the result».

**Причина.** Upstream закрепляет jsoncpp 1.8.4, где жёстко включён
`-Werror=conversion`; современные компиляторы (AppleClang 21 и новее) её не
проходят.

**Решение.** Уже применено: в `native/deps/versions.cmake` версия
зафиксирована на **1.9.6** (API-совместима, с исправлениями). Если проблема
возникла после ручной правки версии — верните 1.9.6.

### 7.2. CMake 4: `Compatibility with CMake < 3.5 has been removed`

**Причина.** Часть зависимостей объявляет `cmake_minimum_required` ниже 3.5.

**Решение.** Уже применено в `native/CMakeLists.txt`:
`set(CMAKE_POLICY_VERSION_MINIMUM 3.5 CACHE STRING "Минимальная версия политик CMake")`.
При сборке более старым CMake параметр игнорируется.

### 7.3. asio: ошибки компиляции или несовместимость с C++20

**Причина.** Ядру OpenVPN 3 Core нужна **пропатченная** asio; патчи лежат в
подмодуле `native/openvpn3/deps/asio/patches` и применяются автоматически
скриптом `native/cmake/apply_asio_patches.cmake` на этапе `FetchContent`.

**Решение.** Инициализируйте подмодуль (`git submodule update --init --recursive`)
и удалите `_deps`, чтобы патчи применились заново:

```bash
rm -rf native/build/macos-arm64/_deps
cd native && cmake --preset macos-arm64 && cmake --build --preset macos-arm64
```

### 7.4. `ANDROID_NDK is not set`

**Решение.** Экспортировать переменную с путём к NDK r28 или передать её через
`-DANDROID_NDK=...` (см. §3.3). Установлен должен быть именно **r28**: более
ранние версии не собирают библиотеки с корректным выравниванием под 16 КБ
страницу памяти.

### 7.5. Подмодуль ядра не найден

**Симптом.** `Подмодуль OpenVPN 3 Core не найден в .../native/openvpn3`.

**Решение.** `git submodule update --init --recursive`.

### 7.6. Ошибка линковки `undefined symbol` на mbedTLS/SSL

**Причина.** Рассинхронизация compile definitions: ядро и обвязка должны
собираться с одинаковыми макросами (`USE_MBEDTLS` / `USE_OPENSSL`,
`USE_ASIO`, `HAVE_LZ4`, `ASIO_STANDALONE`).

**Решение.** Не собирайте ядро отдельной ручной командой — используйте пресет:
он задаёт единый набор определений через таргет `zae_openvpn3_flags`.

### 7.7. Gradle: не найдена версия плагина или зависимости

**Решение.** Проверьте доступность репозиториев `google()`, `mavenCentral()` и
`gradlePluginPortal()` (объявлены в `settings.gradle.kts`) и совместимость
`composeMultiplatform` с версией Kotlin в каталоге.

### 7.8. macOS: `SCPreferencesLock` — «нет прав на изменение настроек сети»

**Симптом.** Помощник не может применить или восстановить адреса DNS:
`нет прав на изменение настроек сети (нужны права root)`.

**Причина.** Настройки SystemConfiguration заняты другим процессом — обычно
это `ovpnagent` OpenVPN Connect или другой VPN-клиент. В таком случае ZAE
использует запасной путь (`networksetup -setdnsservers`), но если занят и он,
адреса не применяются.

**Решение.** Закройте другие VPN-клиенты и повторите проверку. В привилегированном
сценарии (`tools/ovpn-test-server/tests/macos-parallel-check.sh`) наличие
конфликтующих клиентов проверяется заранее, и сценарий прерывается с
понятным сообщением.
