# Проект ZAE

## Назначение

ZAE — OpenVPN-клиент для Android TV и macOS (Apple Silicon). Приложение
использует собственное нативное ядро OpenVPN 3 Core, собираемое из исходников,
и общий код на Kotlin Multiplatform с Compose Multiplatform.

Ценность для пользователя:

- Работа с обычными файлами `.ovpn` без конвертации и ручной настройки.
- Параллельные туннели на macOS (несколько профилей одновременно), как в Tunnelblick.
- Современный интерфейс с круглой кнопкой подключения и анимацией состояния.
- Удобный импорт профилей на Android TV: с диска (USB/SAF) и по коду сопряжения
  с настольным приложением по локальной сети.

## Стек и версии

| Компонент | Версия |
|---|---|
| Kotlin | 2.4.21 |
| Compose Multiplatform | 1.12.2 (androidx.compose 1.12.1) |
| Android Gradle Plugin | 9.3.1 |
| Gradle | 9.7.0 |
| compileSdk / targetSdk | 37 |
| minSdk | 28 |
| Android TV | androidx.tv:tv-material 1.1.0, androidx.tv:tv-foundation 1.0.0 |
| OpenVPN 3 Core | `release/3.11.8` (commit `4f3bdef73245d4ee9e8216c5d65baccc9568f6ef`) |
| NDK | r28 |
| CMake | ≥ 3.24 |

Крипто-бэкенд ядра по умолчанию — mbedTLS 2.28.4. Вариант с OpenSSL
(пресет `macos-arm64-openssl`) сравнивается по производительности в M1.

Библиотека `androidx.tv` принята по результатам эксперимента M0:
`tv-material:1.1.0` требует `androidx.compose.*:1.10.3`, а Compose Multiplatform
1.12.2 привносит `androidx.compose.*:1.12.1` — Gradle разрешает обе
зависимости в версию 1.12.1, конфликта нет. Подробности — в
`openspec/changes/m0-repo-scaffold/design.md` (решение D7).

## Структура репозитория

```
zae/
├── shared/          Общий код KMP: домен, движок, дизайн-система, общие компоненты
│   └── src/commonMain/
├── androidApp/      Android TV приложение (Compose + androidx.tv)
├── desktopApp/      macOS приложение (Compose Desktop, packaging в .dmg)
├── native/          Нативный слой C++20
│   ├── core/        Общий нативный слой (zae_core) + обёртка над OpenVPN 3 Core
│   ├── helper/      Привилегированный помощник macOS (LaunchDaemon)
│   ├── jni/         JNI-обвязка для Android (libzae.so)
│   ├── cmake/       CMake-модули, Find-патчи, toolchain-файлы
│   ├── deps/        Версии и контрольные суммы зависимостей
│   └── openvpn3/    Подмодуль с исходниками OpenVPN 3 Core
├── docs/            Архитектура, модель угроз, сборка, тестирование, упаковка
├── openspec/        Спецификации и изменения (см. ниже)
└── gradle/          Каталог версий (libs.versions.toml)
```

## Архитектурные решения

Принятые в M0 решения (полностью — в `openspec/changes/m0-repo-scaffold/design.md`):

1. **Ядро собирается из исходников.** Готового AAR/библиотеки OpenVPN 3 Core для
   Android не существует; публичного C API тоже нет — только C++-класс
   `openvpn::ClientAPI::OpenVPNClient`. Поэтому используется C++-обвязка
   `native/core` и тонкий JNI-мост.
2. **Патченная asio обязательна.** Ядро использует asio; upstream содержит
   7 патчей в `deps/asio/patches`, без них сборка не проходит.
3. **Привилегированный помощник macOS — LaunchDaemon**, а не `osascript` с
   `sudo`: `/Library/PrivilegedHelperTools/zae-helper`, plist
   `/Library/LaunchDaemons/io.github.yokitoki.zae.plist`, IPC через сокет
   `/var/run/zae/helper.sock` (0660) с проверкой UID вызывающей стороны
   через `getpeereid()`.
4. **Разделение общего и платформенного UI.** В `commonMain` живут только
   переиспользуемые компоненты, дизайн-система и доменный слой. Платформенные
   экраны — в `androidMain` и `desktopMain`.
5. **На macOS — один full-tunnel.** Остальные туннели — split-tunnel; при
   конфликте маршрутов приложение отказывает детерминированно, а не
   выбирает «случайный» маршрут.
6. **Публичный API движка** — `expect fun createEngine(ctx): VpnEngine` с
   `StateFlow` сессий и `SharedFlow` событий (контракт зафиксирован в M0).
7. **Конфигурация проверяется до передачи в ядро.** Allowlist директив в
   `native/core/config_validator.cpp`; директивы `up`, `down`, `route-up`,
   `plugin`, `askpass` и прочие, способные запускать внешние программы,
   запрещены. Ядро остаётся источником истины при разборе конфигурации
   (`eval_config()`), а не собственная реализация парсера.
8. **`.ovpn` хранится без шифрования** (права 0600 в приватном каталоге) —
   сознательное решение на уровне продукта, как в OpenVPN Connect и Tunnelblick.
   В Keychain/Keystore хранится только токен сопряжения.

## Границы версии 1

- Только tun-режим, без DCO.
- Аутентификация: логин/пароль, динамический challenge (OTP), статический challenge.
- Один системный VPN на Android; несколько параллельных туннелей на macOS.
- Импорт профилей: диск (SAF/USB) и сопряжение по коду в локальной сети.
  Веб-сервер для выбора файла с компьютера — резервный вариант, не обязателен
  для версии 1.
- Публикация только через GitHub Releases: APK для ручной установки и
  неподписанный DMG.
- Apple Silicon, macOS 13+, Android minSdk 28.

## Процесс разработки

Работа ведётся по milestones M0–M6, каждый из которых оформлен как изменение
OpenSpec в `openspec/changes/` и после выполнения архивируется в
`openspec/specs/`.

| Milestone | Содержание |
|---|---|
| M0 | Каркас репозитория, OpenSpec, модель угроз, CI, сборка ядра |
| M1 | Spike нативной части: ядро на всех ABI, NDK r28, VpnService + JNI, utun, два параллельных туннеля, сравнение OpenSSL/mbedTLS |
| M2 | Интеграция с платформами: LaunchDaemon, защищённый IPC, RouteManager/DnsManager/NetworkStateReconciler, foreground service, kill switch |
| M3 | Доменный слой и общий UI |
| M4 | Платформенный UX: TV (leanback, фокус, SAF) и macOS (menu bar, multi-tunnel) |
| M5 | Защищённое сопряжение: mDNS, SPAKE2, шифрованный канал, отзыв |
| M6 | Релиз: анимации, подпись, документация, нагрузочные прогоны |

Артефакты OpenSpec пишутся на русском языке; структурные заголовки и
`SHALL`/`MUST` в спецификациях остаются на английском. Идентификаторы в коде,
имена API и сообщения коммитов — на английском. Тексты интерфейса — русский
и английский.

Команды:

```bash
openspec list --json                       # список изменений
openspec validate --all --strict           # проверка всех артефактов
openspec archive <change-id>               # архивирование выполненного изменения
```

## Сборка и проверка

```bash
./gradlew build                                          # весь проект
./gradlew :androidApp:assembleDebug                     # APK для Android TV
./gradlew :desktopApp:packageDistributionForCurrentOS   # .dmg для macOS
./gradlew :native:buildNativeMacos                       # нативный слой через Gradle

cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64
ctest --test-dir build/macos-arm64 --output-on-failure
```

## Лицензия

Проект распространяется по Apache License 2.0. Ядро OpenVPN 3 Core включено
подмодулем и лицензируется по MPL-2.0 OR AGPL-3.0-only WITH
openvpn3-openssl-exception; проект выбрал MPL-2.0, поэтому исходники ядра
публикуются вместе с релизом (см. `NOTICE` и `docs/packaging.md`).
