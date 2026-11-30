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
| `macos-arm64` | macOS 13+ | arm64 (Apple Silicon) | mbedTLS 2.28.4 |
| `macos-arm64-openssl` | macOS 13+ | arm64 | системный OpenSSL |
| `android-arm64-v8a` | Android | arm64-v8a | mbedTLS 2.28.4 |
| `android-armeabi-v7a` | Android | armeabi-v7a | mbedTLS 2.28.4 |
| `android-x86_64` | Android | x86_64 (эмулятор) | mbedTLS 2.28.4 |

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
| mbedTLS | 2.28.4 | Apache-2.0 |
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
ошибкой `Use only one crypto backend`. Сравнение производительности OpenSSL и
mbedTLS (AES-128/256-GCM, ChaCha20-Poly1305) — часть плана тестирования, см.
[`testing.md`](testing.md).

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

Ожидаемый вывод smoke-теста (8 проверок): директивы `remote` и `dev`
разрешены, `up` и `plugin` запрещены, образец профиля проходит валидацию,
профиль с директивой `up` отклоняется, ядро разбирает профиль без ошибок и
возвращает имя профиля; итог — `Все проверки пройдены`.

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
