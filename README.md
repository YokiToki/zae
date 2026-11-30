# ZAE

**ZAE** — OpenVPN-клиент для Android TV и macOS (Apple Silicon) на Kotlin
Multiplatform и Compose Multiplatform с собственным нативным ядром
**OpenVPN 3 Core**, собираемым из исходников.

Проект не является обёрткой над готовым клиентом: ядро OpenVPN 3 Core
подключается как git-подмодуль, компилируется вместе с приложением и
управляется собственным слоем жизненного цикла сессий.

---

## Возможности

* **Параллельные туннели на macOS.** На macOS одновременно работают несколько
  VPN-соединений: не более одного full-tunnel, остальные — split-tunnel с
  собственными маршрутами.
* **Поддержка `.ovpn`.** Профили импортируются в формате `.ovpn`; конфигурация
  проверяется по allowlist директив до передачи в привилегированный слой и
  разбирается ядром (`eval_config`).
* **Удобный импорт на TV.** Профиль можно перенести с другого устройства по
  защищённому каналу (mDNS-обнаружение + PAKE/SPAKE2 с шестизначным кодом)
  без ручного копирования по USB.
* **Современный интерфейс.** Круглая кнопка подключения с анимацией состояния,
  Compose Multiplatform, локализация ru/en.
* **Референсы.** Заимствованы проверенные подходы из **Tunnelblick** и
  **OpenVPN Connect**: формат профилей, работа с системными сетевыми
  настройками, поведение при потере связи.

---

## Статус проекта

Проект находится на этапе **M0 — каркас репозитория** (см. `openspec/changes/`).

Фактическое состояние на текущий момент:

* ✅ Gradle-каркас собирается: `./gradlew build` проходит, собираются модули
  `shared`, `androidApp`, `desktopApp`, `native`.
* ✅ Нативное ядро OpenVPN 3 Core собирается **из исходников** для macOS
  arm64: `cmake --preset macos-arm64` + `cmake --build --preset macos-arm64`
  дают `libzae_core.a`, `libzae_openvpn3_static.a` и бинарник помощника.
* ✅ Есть интеграционный smoke-тест `zae_smoke_test`: он создаёт настоящий
  клиент `openvpn::ClientAPI::OpenVPNClient`, проверяет allowlist директив
  (`up` и `plugin` отклоняются) и разбор профиля ядром (`eval_config`).
* ⏳ Привилегированный помощник macOS как LaunchDaemon, защищённый IPC,
  полноценная работа `VpnService` на Android, доменный слой, UX и
  сопряжение устройств — этапы M2–M5.

Подробный план работ: `openspec/changes/` и `docs/architecture.md`.

---

## Требования

| Компонент | Требование |
|---|---|
| macOS | 13+ на Apple Silicon (arm64) |
| Android | minSdk 28 (Android 9), Android TV |
| JDK | 17 |
| Gradle | 9.7.0 (через `./gradlew`, wrapper в репозитории) |
| CMake | 3.25+ (пресеты используют schema `version 6`; в `CMakePresets.json` `cmakeMinimumRequired` — 3.22) |
| Android NDK | r28 |
| Прочее | Xcode Command Line Tools, Android SDK (Ninja необязателен: по умолчанию CMake использует `Unix Makefiles`) |

---

## Быстрый старт

### Инициализация подмодуля с ядром

```bash
git clone --recurse-submodules https://github.com/YokiToki/zae.git
cd zae
# либо, если клонировали без подмодулей:
git submodule update --init --recursive
```

### Сборка Gradle-модулей

```bash
./gradlew build                                   # сборка всех модулей
./gradlew :androidApp:assembleDebug              # APK для Android TV
./gradlew :desktopApp:packageDistributionForCurrentOS   # .app/.dmg для macOS
```

### Сборка нативного слоя

```bash
cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64
./build/macos-arm64/core/zae_smoke_test
```

Полные инструкции, описание всех пресетов и разбор типичных ошибок —
в [`docs/build.md`](docs/build.md).

---

## Структура репозитория

```
zae/
├── shared/        общий KMP-модуль: домен, engine API, дизайн-система,
│                  переиспользуемые Compose-компоненты (commonMain)
├── androidApp/    приложение Android TV (namespace io.github.yokitoki.zae.tv)
├── desktopApp/    приложение macOS на Compose Desktop (packageName ZAE)
├── native/        нативный слой C++20:
│   ├── core/      общий слой жизненного цикла сессий (статическая библиотека zae_core)
│   ├── helper/    привилегированный помощник macOS (zae-helper, LaunchDaemon)
│   ├── jni/       JNI-обвязка Android (libzae.so)
│   ├── openvpn3/  git-подмодуль с исходниками OpenVPN 3 Core
│   ├── cmake/     CMake-модули, Find*.cmake, toolchain-файлы
│   ├── deps/      зафиксированные версии и SHA256 зависимостей
│   └── scripts/   скрипты установки помощника (M2)
├── docs/          документация: архитектура, модель угроз, сборка,
│                  тестирование, дистрибуция
├── openspec/      спецификации проекта (proposal / design / tasks / spec)
└── gradle/        version catalog (libs.versions.toml) и Gradle wrapper
```

---

## Лицензия

Проект **ZAE** распространяется по лицензии **Apache-2.0** — полный текст в
[`LICENSE`](LICENSE).

В состав проекта включено ядро **OpenVPN 3 Core** (`OpenVPN/openvpn3`,
ветка `released`, тег `release/3.11.8`), распространяемое по лицензии
**MPL-2.0 OR AGPL-3.0-only WITH openvpn3-openssl-exception**. Для проекта
зафиксирован выбор **MPL-2.0**: copyleft-обязательства ядра остаются
file-scoped, а исходники ядра публикуются вместе с релизом.

Подробности — в файле [`NOTICE`](NOTICE). Модель угроз и ограничения
безопасности описаны в [`docs/threat-model.md`](docs/threat-model.md).
