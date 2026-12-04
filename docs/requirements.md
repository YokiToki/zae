# Системные требования и ограничения ZAE

Документ описывает, на каких системах работает ZAE, что требуется от
оборудования и ПО, и какие ограничения действуют в релизе 0.1.0.

Связанные документы: [`installation.md`](installation.md) (установка и
обновление), [`rollback.md`](rollback.md) (откат), [`changelog.md`](changelog.md)
(описание релиза), [`packaging.md`](packaging.md) (сборка и дистрибуция),
[`macos-helper.md`](macos-helper.md) (помощник macOS).

---

## 1. Сводная таблица

| Платформа | ОС | Архитектура | Минимальная версия | Канал установки |
|---|---|---|---|---|
| Android TV | Android 9 (API 28) и новее | arm64-v8a, armeabi-v7a | API 28 | APK, sideload |
| Android (эмулятор) | Android 9 и новее | x86_64 | API 28 | APK, sideload |
| macOS | macOS 13 (Ventura) и новее | arm64 (Apple Silicon) | 13.0 | DMG + LaunchDaemon-помощник |

Источники значений: `gradle/libs.versions.toml` (`android-minSdk = "28"`,
`android-targetSdk = "37"`), `androidApp/build.gradle.kts` (`minSdk`,
`targetSdk`, `abiFilters`), `native/cmake/toolchains/macos.cmake`
(`CMAKE_OSX_DEPLOYMENT_TARGET "13.0"`, `CMAKE_OSX_ARCHITECTURES "arm64"`),
пресет `macos-arm64` в `native/CMakePresets.json`.

---

## 2. Android TV

### 2.1. ОС и устройство

| Параметр | Значение | Где задано |
|---|---|---|
| `minSdk` | 28 (Android 9) | `gradle/libs.versions.toml` → `android-minSdk` |
| `targetSdk` | 37 | `gradle/libs.versions.toml` → `android-targetSdk` |
| `compileSdk` | 37.1 | `gradle/libs.versions.toml` → `android-compileSdk` / `android-compileSdkMinor` |
| `applicationId` | `io.github.yokitoki.zae.tv` | `androidApp/build.gradle.kts` |
| ABI | `arm64-v8a`, `armeabi-v7a`, `x86_64` | `androidApp/build.gradle.kts` → `defaultConfig.ndk.abiFilters` |

Требования к устройству:

* **Android TV (leanback).** Приложение объявляет
  `<uses-feature android:name="android.software.leanback" android:required="true" />`,
  поэтому на обычных телефонах и планшетах оно не устанавливается, а на
  Android TV — обязательно.
* **Экранная клавиатура и мышь не требуются.** Интерфейс рассчитан на
  навигацию D-pad'ом: `<uses-feature android:name="android.hardware.touchscreen"
  android:required="false" />`, ориентация экрана — landscape.
* **Поддержка 16 КБ страниц памяти.** Нативная библиотека собирается NDK r28,
  нативные библиотеки упаковываются без legacy-раскладки
  (`useLegacyPackaging = false`), поэтому APK совместим с требованием
  выравнивания под 16 КБ (Android 15+). Проверка:
  `zipalign -c -P 16 4 <apk>`.

### 2.2. Разрешения

| Разрешение | Когда нужно | Основание |
|---|---|---|
| `NEARBY_WIFI_DEVICES` | Android 13 (API 33) и новее — поиск соседних устройств ZAE по mDNS | `androidApp/src/main/AndroidManifest.xml` |
| `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE` | Android 12 (API 32) и ниже — там `NEARBY_WIFI_DEVICES` ещё не существует, и обнаружение работает через состояние Wi-Fi | тот же манифест |
| `INTERNET`, `ACCESS_NETWORK_STATE` | работа туннеля и контроль сети | тот же манифест |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | постоянное foreground-уведомление во время работы туннеля | тот же манифест |
| `POST_NOTIFICATIONS` | показ уведомления о VPN-соединении (Android 13+) | тот же манифест |
| `BIND_VPN_SERVICE` | выдаётся **системой** только после явного подтверждения пользователя в системном диалоге | `ZaeVpnService` |

Разрешение `NEARBY_WIFI_DEVICES` запрашивается во время работы на экране
обнаружения; без него поиск устройств не запускается
(`androidApp/src/main/kotlin/io/github/yokitoki/zae/tv/ui/TvDiscoveryPermission.kt`).
Флаг `usesPermissionFlags="neverForLocation"` означает, что приложение не
использует Wi-Fi и Bluetooth для вычисления местоположения, поэтому
`ACCESS_FINE_LOCATION` не требуется.

### 2.3. Ограничения Android

* **Только один системный VPN.** `VpnService.Builder` создаёт единственный
  туннель: параллельные туннели на Android невозможны (ограничение
  платформы, [`architecture.md`](architecture.md), раздел 5). Это, в отличие от
  macOS, не следствие политики приложения.
* **Установка из неизвестных источников** включается пользователем на
  устройстве — автоматизировать установку нельзя.
* **Отсутствие автоматического обновления:** APK ставится вручную (sideload).
* **Только arm64/armeabi-v7a/x86_64** — APK под другие ABI не собирается.

---

## 3. macOS

### 3.1. ОС и архитектура

| Параметр | Значение | Где задано |
|---|---|---|
| Минимальная версия ОС | macOS 13.0 (Ventura) | `native/cmake/toolchains/macos.cmake` → `CMAKE_OSX_DEPLOYMENT_TARGET` |
| Архитектура | `arm64` (Apple Silicon) | `native/cmake/toolchains/macos.cmake` → `CMAKE_OSX_ARCHITECTURES`, пресет `macos-arm64` |
| Минимальная версия JDK | 17 | `jvmToolchain(17)` в `desktopApp/build.gradle.kts` и `androidApp/build.gradle.kts` |

Сборка под `x86_64` (Intel) не поддерживается: пресет `macos-arm64` и
toolchain-файл задают `arm64`, отдельного пресета для Intel в
`native/CMakePresets.json` нет. Универсальный бинарник собирается вручную
через `CMAKE_OSX_ARCHITECTURES`, но релизным артефактом это не является.

### 3.2. Помощник с правами root

Приложение самостоятельно не может поднять `utun`-интерфейс и изменить
маршруты и DNS: эти операции требуют прав root. Поэтому на macOS
обязательна установка привилегированного помощника (`zae-helper`) как
LaunchDaemon:

| Путь | Назначение |
|---|---|
| `/Library/PrivilegedHelperTools/zae-helper` | исполняемый файл помощника (работает от root) |
| `/Library/LaunchDaemons/io.github.yokitoki.zae.plist` | описание службы для `launchd` |
| `/var/run/zae/helper.sock` | unix-сокет IPC |
| `/var/run/zae/allowed-uid` | UID пользователя, которому разрешена работа с помощником |
| `/var/log/zae-helper.log` | журнал помощника |

Установка выполняется скриптом `native/scripts/install-helper.sh` (с `sudo`),
проверка — `native/scripts/verify-helper.sh`. Подробности — в
[`macos-helper.md`](macos-helper.md) и [`installation.md`](installation.md).

Дополнительно macOS требует разрешения на VPN-доступ приложения:
«Системные настройки → Конфиденциальность и безопасность → VPN».

### 3.3. Доступ к локальной сети (mDNS)

Поиск соседних устройств ZAE использует mDNS (служба `_zae._tcp` в домене
`local.`). На macOS 15 (Sequoia) и новее система требует разрешения
**Local Network** для приложения, обращающегося к локальной сети, а
приложение должно объявлять в `Info.plist` ключ:

```xml
<key>NSLocalNetworkUsageDescription</key>
<string>ZAE использует локальную сеть для поиска соседних устройств и передачи профилей.</string>
```

> **Текущее состояние.** Ключ добавляется в `Info.plist` собранного
> пакета задачей `macosInfoPlist` в `desktopApp/build.gradle.kts`: Compose
> Desktop не даёт задать `infoPlistSettings` извне, поэтому сборка правит
> готовый файл через `PlistBuddy`. Там же добавляется `NSBonjourServices`
> со службой `_zae._tcp`. Оба ключа проверяются в CI на macOS-раннере.

### 3.4. Требования к инструментам (для установки из исходников)

* Xcode Command Line Tools (`clang++`);
* CMake 3.22+ (в `native/CMakePresets.json` — `cmakeMinimumRequired` 3.22,
  schema пресетов — версия 6, то есть CMake 3.25+);
* Ninja необязателен: по умолчанию CMake использует `Unix Makefiles`.

---

## 4. Ограничения релиза 0.1.0

### 4.1. Нотаризация macOS не выполнена

> **Статус: планируется позже.**
>
> DMG распространяется **без подписи Developer ID и без нотаризации Apple**.
> Gatekeeper показывает предупреждение «Приложение не прошло проверку
> разработчика», и первый запуск требует ручного разрешения
> («Системные настройки → Конфиденциальность и безопасность → Открыть в
> любом случае»). Целевой процесс подписи и нотаризации описан в
> [`packaging.md`](packaging.md), раздел 4.3; в объём релиза 0.1.0 он не
> входит.

### 4.2. Туннели и маршрутизация

* **macOS: не более одного full-tunnel.** Маршрут по умолчанию может
  принадлежать только одному туннелю; остальные — split-tunnel со своими
  маршрутами. Попытка поднять второй full-tunnel отклоняется сразу и с
  понятным сообщением ([`architecture.md`](architecture.md), раздел 6).
* **macOS: число параллельных туннелей ограничено числом `utun`-интерфейсов.**
  Каждый туннель поднимает свой `utunN`; на macOS их количество конечно, и
  каждый интерфейс, маршрут и DNS-запись занимают ресурс системы. Практически
  это единицы-десятки параллельных туннелей, а не произвольное число.
* **Android: только один туннель.** Ограничение платформы
  (`VpnService`), а не политика приложения.
* **Android: маршрут по умолчанию в туннель — начиная с Android 10 (API 29).**
  На Android 9 (API 28) доступен только маршрут к подсети туннеля:
  возможность направить весь трафик через `VpnService` платформа дала
  с версии 10. Раздельный DNS на Android ограничен системными
  возможностями платформы.
* **DNS применяется системно только для основного соединения** на macOS;
  split-DNS вне объёма v1.
* **IPv6:** в full-tunnel блокируется (ни в туннель, ни в обход) — чтобы
  исключить утечку метаданных; в split-tunnel пропускается по явному решению
  пользователя (переключатель IPv6, настройка хранится в профиле).

### 4.3. Обнаружение мёртвого peer

Ядро OpenVPN 3 Core **не определяет мёртвый peer** по UDP: директива
`ping-restart`, которую сервер присылает в push-операциях, работает только
для DCO. Поэтому ZAE добавляет `ping-restart 15` при нормализации
конфигурации (`native/core/config_validator.cpp`) — без него ядро не замечает
оборванный UDP-пинг и kill switch не срабатывает. Обнаружение занимает
около 30 секунд — это ограничение ядра для UDP, а не задержка в ZAE.
Дополнительно на Android приложение сравнивает счётчики туннеля: трафик
уходит, а ответа нет дольше 45 секунд — признак умершего туннеля.

### 4.4. Прочее

* **Автоматического обновления нет** — ни приложения, ни помощника. Обновление
  выполняется вручную, процедура — в [`installation.md`](installation.md).
* **Канал публикации один** — GitHub Releases. Google Play и Mac App Store не
  используются.
* **Файлы `.ovpn` хранятся без шифрования** — осознанное решение, описанное в
  [`threat-model.md`](threat-model.md). Секреты (пароль, OTP, `auth-token`)
  живут только в памяти ядра и вводятся пользователем на каждый запуск.
* **Помощник macOS работает от root.** Устанавливать его следует только из
  официального релиза после проверки `SHA256SUMS`.
* **Требуется ручная установка помощника** — приложение не может установить
  его самостоятельно без подтверждения пользователя.
* **В CI нет прогонов на физических устройствах** — проверки выполняются на
  эмуляторе Android TV и на macOS-раннере; сценарии, требующие реального
  устройства или реального OpenVPN-сервера, отмечены в
  [`testing.md`](testing.md) и [`e2e-report.md`](e2e-report.md).
