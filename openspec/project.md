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

### Решения M2 (полностью — в `openspec/changes/m2-native-platform-integration/design.md`)

Ссылки на спецификации даны относительно
`openspec/changes/m2-native-platform-integration/specs/`.

9. **Граница ответственности ядра и платформенного адаптера.** Ядро OpenVPN
   отвечает за получение, разбор и интерпретацию push-опций, а платформенный
   адаптер — за применение полученных сетевых настроек к операционной
   системе. Push-опции не разбираются вручную: применяются обратные вызовы
   `TunBuilderBase`. Если критичные настройки применить нельзя, соединение
   не создаётся — «подключено» без работающего туннеля не сообщается.
   Спецификации: `native-core-build`, `android-vpn-service`.

10. **Три представления профиля.** `OriginalProfile` — то, что прислал
    пользователь; `ConnectionPolicy` — правила приложения (DNS, маршруты,
    kill switch); `EffectiveTunnelConfig` — то, что ушло в систему. Push-опции
    сервера никогда не записываются обратно в `.ovpn`: файл остаётся таким,
    каким его дал пользователь. Спецификация: `native-core-build`.

11. **Привилегированный помощник — LaunchDaemon.** `/Library/PrivilegedHelperTools/zae-helper`,
    plist `/Library/LaunchDaemons/io.github.yokitoki.zae.plist`, сокет
    `/var/run/zae/helper.sock` с правами 0600 и владельцем из файла
    `/var/run/zae/allowed-uid`. `KeepAlive` и `ThrottleInterval 10` поднимают
    помощник после аварии; при старте восстанавливается состояние DNS.
    Спецификация: `privileged-helper`.

12. **Защищённый IPC версии 1.** Бинарные кадры с фиксированным заголовком,
    рукопожатие с объявлением версии, проверка UID подключившейся стороны
    через `getpeereid()`, ограничение частоты подключений и команд, журнал
    аудита привилегированных операций. Секреты (`auth-token`, пароль,
    ответ на challenge) в журналы не попадают. Спецификация:
    `privileged-helper`, `helper-ipc`, `vpn-authentication`.

13. **Реестр сетевого состояния.** Владение каждым применённым изменением
    системы помечается явно: `Ours` — наше, `Reset` — сброшено, `Foreign` —
    чужое. Чужие изменения (например, `DNS` слота другого клиента OpenVPN)
    не трогаются: при конфликте ZAE уступает DNS целиком. Приложение
    MacDNS ядра отключено патчем, `restore()` пропускает `Foreign`.
    Спецификация: `network-state-management`.

14. **Системный DNS не должен переставать работать.** DNS применяется
    системно только сессией-владельцем слота на macOS; на Android слота
    нет, DNS каждого туннеля задаётся его `VpnService.Builder`. Восстановление
    выполняется на всех путях выхода, включая аварийное завершение
    помощника. Спецификация: `network-state-management`.

15. **Kill switch на Android — интерфейс-заглушка, а не флаг.** Флаг
    `setBlocking(true)` задаёт режим дескриптора, а не блокировку трафика.
    При разрыве вместо туннеля поднимается интерфейс без адресов туннеля и с
    маршрутом по умолчанию: трафик уходит в него и наружу не выходит. Заглушка
    снимается при поднятии настоящего туннеля, при отключении и при отзыве
    разрешения VPN. Спецификация: `android-vpn-service`.

16. **Умерший туннель обнаруживается приложением.** Ядро OpenVPN 3 в
    пользовательском режиме не следит за простоями: `ping-restart` из
    push-опций работает только для DCO, а UDP обрыв не сообщает. Сторожевой
    таймер сравнивает счётчики: исходящий трафик есть, а ответа нет дольше
    45 секунд — туннель считается умершим. Простой туннель без трафика
    умершим не считается. Спецификация: `android-vpn-service`.

17. **Основная сеть, а не сеть по умолчанию.** Пока туннель поднят, сетью по
    умолчанию для приложения становится сам туннель. Наблюдение за сетью
    ведётся по транспортам (Wi-Fi, мобильная сеть, Ethernet), иначе смена
    основной сети под туннелем осталась бы незамеченной. Спецификация:
    `android-vpn-service`.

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
`openspec/specs/`. Дополнения к закрытому этапу, выполняемые до закрытия
следующего, получают буквенный суффикс (M5a).

| Milestone | Содержание |
|---|---|
| M0 | Каркас репозитория, OpenSpec, модель угроз, CI, сборка ядра |
| M1 | Spike нативной части: ядро на всех ABI, NDK r28, VpnService + JNI, utun, два параллельных туннеля, сравнение OpenSSL/mbedTLS |
| M2 | Интеграция с платформами: LaunchDaemon, защищённый IPC, RouteManager/DnsManager/NetworkStateReconciler, foreground service, kill switch |
| M3 | Доменный слой и общий UI |
| M4 | Платформенный UX: TV (leanback, фокус, SAF) и macOS (menu bar, multi-tunnel) |
| M5 | Защищённое сопряжение: mDNS, SPAKE2, шифрованный канал, отзыв |
| M5a | Импорт профиля `.ovpn` с диска в настольной версии (дополнение к M5, выполняется до закрытия M6) |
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
