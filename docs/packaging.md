# Дистрибуция и выпуск ZAE

Документ описывает, как собираются и распространяются артефакты проекта:
Android APK для ручной установки, macOS DMG, требования к версиям, подписи и
нотаризации, а также обязательное распространение исходников ядра OpenVPN 3
Core по лицензии MPL-2.0.

Связанные документы: [`build.md`](build.md), [`testing.md`](testing.md),
[`installation.md`](installation.md) (установка и обновление),
[`requirements.md`](requirements.md) (системные требования и ограничения),
[`rollback.md`](rollback.md) (процедура отката),
[`changelog.md`](changelog.md) (описание релиза),
[`../NOTICE`](../NOTICE).

---

## 1. Канал распространения

**Единственный разрешённый канал публикации — GitHub Releases** репозитория
`YokiToki/zae`. Публикация в Google Play и Mac App Store на текущем этапе не
предусмотрена; автоматическое обновление приложения и helper'а в объём v1 не
входит.

Причины: приложение устанавливает привилегированный помощник macOS, а сборка
для Android TV предназначена для ручной установки (sideload) на ограниченном
круге устройств. Решение о выходе в магазины может быть принято позже отдельным
изменением.

---

## 2. Версионирование

Используется semver с номером сборки.

| Артефакт | Поле | Текущее значение | Где задано |
|---|---|---|---|
| Android | `versionCode` | 1 | `gradle.properties` → `zae.build` |
| Android | `versionName` | 0.1.0 | `gradle.properties` → `zae.version` |
| Проект | `version` | 0.1.0 | `gradle.properties` → `zae.version` |
| macOS | `packageVersion` | 0.1.0 | `gradle.properties` → `zae.version` |

Правила:

* `versionCode` (Android) — целое число, увеличивается на 1 при каждом
  публичном релизе; используется для обновления по `adb install -r`.
* `versionName` — semver без префикса `v`: `MAJOR.MINOR.PATCH`.
* Тег релиза в GitHub совпадает с `versionName` с префиксом `v`
  (например, `v0.1.0`).
* Единственный источник версии — `gradle.properties`: свойства `zae.version`
  и `zae.build`. Модули читают их через `providers.gradleProperty(...)`,
  поэтому версия не дублируется в build-файлах и не может в них
  разойтись. Значения `versionName`, `version` и `packageVersion` приходят
  из `zae.version`, а `versionCode` — из `zae.build`.
* Перед релизом нужно увеличить `zae.build` в `gradle.properties`: без
  этого Android не примет обновление поверх уже установленного пакета.

---

## 3. Android: APK для ручной установки

### 3.1. Сборка

```bash
./gradlew :androidApp:assembleDebug      # APK для тестирования
./gradlew :androidApp:assembleRelease    # релизный APK (сейчас неподписанный — см. §3.3)
```

Результат: `androidApp/build/outputs/apk/{debug,release}/`
(`androidApp-debug.apk`, `androidApp-release-unsigned.apk`).

### 3.1.1. Иконка и баннер

На домашнем экране Android TV приложение показывается баннером, а в
списке приложений — иконкой. Обе они рисуются знаком ZAE на подложке
фирменного цвета `#111318`, а сам знак — акцентным `#AFC6FF`.

Файлы:

| Ресурс | Путь | Назначение |
|---|---|---|
| Баннер | `androidApp/src/main/res/drawable/app_banner.xml` | домашний экран Android TV (320×180) |
| Иконка | `androidApp/src/main/res/mipmap/ic_launcher.xml` | лаунчеры без адаптивных иконок |
| Иконка (adaptive) | `androidApp/src/main/res/mipmap-anydpi-v26/ic_launcher.xml` | современные лаунчеры |
| Передний слой | `androidApp/src/main/res/drawable/ic_launcher_foreground.xml` | знак в адаптивной иконке |
| Подложка | `androidApp/src/main/res/values/colors.xml` | цвет `zae_icon_background` |

Знак вписан в безопасную зону адаптивной иконки (центральные 72×72 при
108×108) и занимает по высоте 44 единицы: любая маска лаунчера оставляет
его целиком видимым.

Все контуры берутся из исходного вектора `docs/branding/zae-banner.svg`.
Чтобы правки одного знака не разошлись по пяти файлам, их согласованность
проверяется скриптом:

```bash
bash tools/check-branding.sh
```

Скрипт сверяет контур знака и фирменные цвета в баннере, обеих иконках,
эталонном векторе в документации и общем компоненте интерфейса, а также
проверяет, что манифест ссылается на `@mipmap/ic_launcher`. Проверка
выполняется в CI.

### 3.2. Требования к устройствам

* `minSdk` 28 (Android 9), `targetSdk` 37, `compileSdk` 37.
* Android TV (leanback), `applicationId` и `namespace` — `io.github.yokitoki.zae.tv`.
* Наличие `.so` для нужных ABI: сборка `libzae.so` выполняется нативным
  слоем (`android-arm64-v8a`, `android-armeabi-v7a`, `android-x86_64`).
  Подключение `externalNativeBuild` к `androidApp` пока не настроено, поэтому
  собранные `.so` в APK не попадают.
* Требуется согласованность ABI: APK для arm64-v8a и armeabi-v7a на
  устройствах Android TV.

### 3.3. Подпись

Релизный APK подписывается отдельным ключом, **не** debug-ключом:

* ключ релиза хранится вне репозитория; в репозитории — только публичная
  часть (отпечаток сертификата) и инструкция по выпуску ключа;
* конфигурация подписи задаётся через `~/.gradle/gradle.properties`
  (пути к keystore и пароли) либо через переменные окружения, чтобы секреты
  не попадали в репозиторий;
* на текущем этапе блока `signingConfigs` в `androidApp/build.gradle.kts` ещё
  нет, поэтому `assembleRelease` даёт неподписанный APK
  (`androidApp-release-unsigned.apk`); добавление подписи — отдельная задача
  перед первым публичным релизом;
* проверка подписи: `apksigner verify --verbose --print-certs <apk>`;
* проверка выравнивания (16 КБ страница памяти, Android 15+):
  `zipalign -c -P 16 4 <apk>`;
* проверка выравнивания ELF-секций нативной библиотеки — отдельная стадия CI.

Установка на устройство:

```bash
adb install -r zae-<version>-android.apk
```

Обновление по той же команде сохраняет данные приложения, так как подпись
совпадает.

### 3.4. Ограничения

* Публикация в Google Play не выполняется; APK распространяется через
  GitHub Releases и устанавливается вручную.
* На устройствах Android TV включение установки из неизвестных источников
  выполняется пользователем.
* Разрешение `BIND_VPN_SERVICE` выдаётся системой только после явного
  подтверждения пользователя в системном диалоге — приложение не может его
  получить молча.

---

## 4. macOS: DMG

### 4.1. Сборка

Конфигурация `nativeDistributions` в `desktopApp/build.gradle.kts`:

```kotlin
compose.desktop {
    application {
        mainClass = "io.github.yokitoki.zae.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "ZAE"
            packageVersion = zaeSemver
            description = "ZAE — OpenVPN client"
            vendor = "YokiToki"
            macOS {
                iconFile.set(file("icons/zae.icns"))
            }
        }
    }
}
```

Значение `zaeSemver` берётся из свойства `zae.version` в
`gradle.properties` — это единственный источник версии, поэтому в
build-файле она не дублируется.

Иконка приложения — `desktopApp/icons/zae.icns`. Без неё Compose
подставляет стандартный знак, и в Dock и Finder пользователь видит не
логотип ZAE. Файл собирается из исходного вектора
`docs/branding/zae-banner.svg` скриптом:

```bash
bash tools/make-app-icon.sh
```

Скрипту нужны `rsvg-convert` (рендеринг SVG) и `iconutil` (сборка `.icns`,
только macOS). Готовый файл лежит в репозитории, поэтому машина сборки не
обязана иметь средства рисования; пересобирать иконку нужно только после
правки вектора.

Команды:

```bash
./gradlew :desktopApp:packageDistributionForCurrentOS   # текущая ОС
./gradlew :desktopApp:packageDmg                        # только DMG
```

Результат: `desktopApp/build/compose/binaries/main/dmg/ZAE-<version>.dmg`.

### 4.2. Требования

* macOS 13+ на Apple Silicon (архитектура `arm64`,
  `CMAKE_OSX_DEPLOYMENT_TARGET=13.0`).
* Нативный слой `zae-helper` собирается отдельно (`cmake --preset macos-arm64`)
  и устанавливается в `/Library/PrivilegedHelperTools` — см.
  [`build.md`](build.md), раздел 6.
* Пользователь подтверждает установку помощника с правами администратора.

### 4.3. Подпись и нотаризация

До M6 DMG распространяется **без подписи и нотаризации**, с явным
предупреждением в описании релиза: macOS покажет предупреждение о
непроверенном разработчике, а Gatekeeper может потребовать ручного
разрешения.

Целевой процесс (отдельный этап после M6):

1. **Сертификат Developer ID Application** — подписывается `.app` внутри
   DMG; для нотаризации дополнительно нужен `Developer ID Installer` для
   подписи самого `.pkg`/DMG.
2. **Подпись**:
   ```bash
   codesign --force --deep --options runtime \
       --sign "Developer ID Application: <Team Name> (<TEAMID>)" \
       "ZAE.app"
   codesign --verify --deep --strict --verbose=2 "ZAE.app"
   ```
3. **Нотаризация** — загрузка контейнера и ожидание результата:
   ```bash
   xcrun notarytool submit "ZAE-<version>.dmg" \
       --keychain-profile "zae-notary" --wait
   xcrun stapler staple "ZAE-<version>.dmg"
   ```
4. **Проверка**: `spctl --assess --type execute --verbose=4 "ZAE.app"`.

Требования к аккаунту разработчика и сертификатам — вне репозитория; секреты
не коммитятся.

### 4.4. Установка помощника

Приложение не может установить помощник самостоятельно без подтверждения
пользователя. Установка выполняется скриптом
`native/scripts/install-helper.sh` либо вручную по инструкции в
[`build.md`](build.md). Пользователю показывается запрос административных прав
стандартным механизмом macOS (`osascript` с `with administrator privileges`).

---

## 5. Исходники OpenVPN 3 Core (MPL-2.0)

Распространение ядра под лицензией MPL-2.0 накладывает обязательства, которые
выполняются следующим образом:

1. **Исходники доступны получателю.** Ядро публикуется в репозитории проекта
   как git-подмодуль `native/openvpn3` (ветка `released`, тег `release/3.11.8`,
   коммит `4f3bdef73245d4ee9e8216c5d65baccc9568f6ef`).
2. **Исходники включаются в релиз.** В каждый релиз добавляется архив
   исходников ядра (`openvpn3-release-3.11.8.tar.gz`) вместе с копией
   `LICENSE` ядра (MPL-2.0), каталогом `LICENSES` и текстом исключения
   OpenSSL. Альтернативно — ссылка на тег подмодуля в репозитории с
   указанием коммита.
3. **Уведомление.** Каждый релиз содержит `NOTICE` с указанием лицензии
   ядра, выбора MPL-2.0 и обязанности предоставления исходников.
4. **Модификации публикуются.** Если в исходники ядра внесены изменения, они
   публикуются одновременно с модифицированной бинарной формой, под MPL-2.0,
   с описанием правок.
5. **Лицензия ядра не ухудшается.** Код ядра распространяется по MPL-2.0;
   согласно §3.3 MPL-2.0 получатель вправе дополнительно распространять
   Covered Software ядра на условиях Secondary License (более строгой
   copyleft-лицензии) — файлы ядра не содержат уведомления
   «Incompatible With Secondary Licenses».

### 5.1. Сборка архива исходников ядра

Архив исходников собирается скриптом `tools/package-core-sources.sh`:

```bash
bash tools/package-core-sources.sh
```

Скрипт:

1. проверяет, что подмодуль `native/openvpn3` инициализирован (иначе
   завершается с ошибкой и подсказкой
   `git submodule update --init --recursive`);
2. определяет фактическую версию ядра (тег и коммит) в подмодуле;
3. выгружает исходники командой
   `git -C native/openvpn3 archive --format=tar --prefix=openvpn3-<версия>/ <коммит>`
   — в архив попадает ровно состояние коммита, без мусора рабочего дерева;
4. добавляет внутрь архива файл `CHANGES-ZAE.md` со списком изменений
   относительно upstream-тега (`git diff --stat` и `git log`) и файл
   `OPENVPN3-SOURCE-INFO.txt` с версией, коммитом и лицензией ядра;
5. упаковывает всё в `dist/openvpn3-<версия>.tar.gz` (+ `.sha256`) и
   печатает путь к архиву и его SHA-256.

Если рабочее дерево подмодуля содержит незакоммиченные правки (например,
изменения ZAE, попадающие в собираемый бинарник), скрипт предупреждает об
этом и сохраняет их отдельным файлом `patches/zae-local-changes.patch` внутри
архива — требование MPL-2.0 о публикации модифицированных исходников.

Проверка состава архива:

```bash
tar -tf dist/openvpn3-release-3.11.8.tar.gz | grep '/CMakeLists.txt$'
# openvpn3-release-3.11.8/CMakeLists.txt
```

### 5.2. Проверка согласованности версии ядра

Версия ядра, указанная в `NOTICE`, должна совпадать с состоянием подмодуля.
Проверка выполняется скриптом `tools/check-core-version.sh`:

```bash
bash tools/check-core-version.sh
```

Скрипт определяет фактический тег и коммит подмодуля, извлекает ожидаемые
значения из `NOTICE` (раздел 2 — таблица «Тег»/«Коммит», раздел 4 — текст про
зафиксированный тег) и сравнивает их. При расхождении он печатает обе
версии и завершается с кодом `1`. Путь к `NOTICE` можно переопределить
переменной окружения `ZAE_NOTICE_FILE` — это используется в тестах:

```bash
ZAE_NOTICE_FILE=/tmp/NOTICE.test bash tools/check-core-version.sh
```

Та же проверка выполняется в CI отдельным job'ом `core-version`
(`.github/workflows/ci.yml`), то есть расхождение версий блокирует merge в
`main` и публикацию релиза.

### 5.3. Проверка самодостаточности патчей к ядру

Патчи ZAE лежат в `native/patches/openvpn3` и накладываются на подмодуль
`native/openvpn3`. Они должны описывать ровно те изменения, которые
попадают в собираемый бинарник: иначе получатель опубликованного архива
исходников собрал бы другое ядро.

Проверка выполняется скриптом `tools/check-core-patches.sh`:

```bash
bash tools/check-core-patches.sh
```

Скрипт клонирует подмодуль в временный каталог, откатывает его на
upstream-тег, накладывает патчи по именам и сравнивает получившийся diff
с diff'ом рабочего дерева подмодуля. Сравнивается сам diff, а не сводка
статистики, чтобы одинаковая сводка не скрыла разное содержимое.

Скрипт падает с кодом `1`, если:

* патч не применим к чистому upstream-тегу;
* набор патчей не описывает все изменения рабочего дерева подмодуля.

Проверка выполняется в CI в том же job'е, что и сверка версии ядра.

---

## 6. Структура релизных артефактов

Релиз с тегом `v<version>` содержит:

| Артефакт | Имя | Описание |
|---|---|---|
| Android APK | `zae-<version>-android.apk` | релизный APK для sideload (после настройки подписи) |
| macOS DMG | `ZAE-<version>.dmg` | подписанный (после M6) образ приложения |
| Помощник macOS | `zae-helper` | привилегированный помощник (не подписан, без нотаризации) |
| Установка помощника | `install-helper.sh`, `verify-helper.sh`, `io.github.yokitoki.zae.plist` | установщик, проверка и шаблон launchd-описания для установки из файлов релиза |
| Исходники ядра | `openvpn3-release-3.11.8.tar.gz` | исходники OpenVPN 3 Core (MPL-2.0) |
| Лицензии | `LICENSE`, `NOTICE` | лицензия проекта и уведомления |
| Контрольные суммы | `SHA256SUMS` | суммы всех артефактов релиза |
| Заметки | в описании релиза | изменения, известные ограничения, инструкции по установке и обновлению, процедура отката |

Workflow `.github/workflows/release.yml` собирает эти файлы следующим образом:

* job `android` — `./gradlew :androidApp:assembleRelease`, результат
  переименовывается в `zae-<version>-android.apk`;
* job `macos` — `./gradlew :native:buildNativeMacos` (ядро, помощник, JNI) и
  `./gradlew :desktopApp:packageDistributionForCurrentOS`, результат
  переименовывается в `ZAE-<version>.dmg`;
* job `sources` — `tools/package-core-sources.sh`, архив исходников ядра;
* job `checksums` — сводит артефакты в один каталог, генерирует `SHA256SUMS`
  (суммы всех файлов релиза, включая `LICENSE` и `NOTICE`) и проверяет их
  командой `sha256sum -c SHA256SUMS`;
* job `publish` — собирает описание релиза из `docs/changelog.md` скриптом
  `tools/release-notes.sh` и загружает собранные файлы в GitHub Releases.

Описание релиза не хранится отдельно от changelog'а: скрипт вырезает из
changelog'а раздел текущей версии, переписывает относительные ссылки на
документацию в абсолютные и проверяет наличие обязательных разделов
(«Что нового», «Известные проблемы», «Инструкции по обновлению»). Если
раздела нет — публикация останавливается с ненулевым кодом.

Проверка целостности скачанного релиза:

```bash
shasum -a 256 -c SHA256SUMS   # macOS
sha256sum -c SHA256SUMS        # Linux
```

Публикация выполняется только job'ом `publish`, который объявляет `needs` на
все обязательные job'ы (`validate`, `core-version`, `android`, `macos`,
`sources`, `checksums`) и выполняется при `if: success()` — падение любой
обязательной проверки оставляет релиз неопубликованным.

Дополнительно в описании релиза указываются: требования к системам (macOS 13+
на Apple Silicon, Android minSdk 28), список известных проблем и процедура
отката (для macOS — снятие LaunchDaemon и удаление помощника; для Android —
удаление APK и сброс VPN-конфигурации в системных настройках).

---

## 7. Проверки перед публикацией

Релиз публикуется только при выполнении всех пунктов:

* `openspec validate --all --strict` — без ошибок;
* `bash tools/check-core-version.sh` — версия ядра в `NOTICE` совпадает с
  состоянием подмодуля `native/openvpn3` (тег и коммит);
* `bash tools/check-core-patches.sh` — патчи к ядру самодостаточны:
  применяются к чистому upstream-тегу и описывают ровно те изменения,
  которые попадают в бинарник;
* `bash tools/check-branding.sh` — оформление всех платформ совпадает с
  исходным вектором: один контур знака и одни фирменные цвета в баннере,
  иконках, эталонном векторе и общем компоненте интерфейса;
* `bash tools/check-docs-paths.sh` — инструкции по установке и откату
  совпадают с кодом: пути в репозитории существуют, системные пути и
  опции скрипта установки названы так же, как в самом скрипте;
* `bash tools/package-core-sources.sh` — архив исходников ядра собран, в
  нём присутствует `CMakeLists.txt` ядра и список изменений;
* `./gradlew build` — код 0;
* `./gradlew :androidApp:assembleRelease` — APK собран; подпись релиза
  настроена (сейчас `signingConfigs` в `androidApp/build.gradle.kts` нет,
  сборка неподписанная);
* `./gradlew :desktopApp:packageDmg` — DMG собран;
* иконка приложения в собранном пакете совпадает с
  `desktopApp/icons/zae.icns` (в Dock и Finder показывается знак ZAE, а не
  стандартный знак Compose);
* `ctest --test-dir native/build/macos-arm64 --output-on-failure` и
  `./native/build/macos-arm64/core/zae_smoke_test` — все проверки пройдены;
* E2E-набор на реальном OpenVPN-сервере — пройден;
* выравнивание 16 КБ (`zipalign -c -P 16 4`) — пройдено;
* версия взята из `gradle.properties`: `zae.version` и `zae.build`
  согласованы, а тег совпадает с `zae.version`;
* `SHA256SUMS` сформирован и проверен;
* установщик помощника работает вне дерева репозитория: пробный запуск
  `bash install-helper.sh --dry-run --no-build` в каталоге с `zae-helper`
  и шаблоном `io.github.yokitoki.zae.plist` проходит, а отсутствие
  бинарника, шаблона или пользователя останавливает установку;
* в релиз включены исходники ядра и файлы `LICENSE` / `NOTICE`.

---

## 8. Матрица поддержки

| Платформа | ОС | Архитектура | Минимальная версия | Канал |
|---|---|---|---|---|
| Android TV | Android 9+ | arm64-v8a, armeabi-v7a | `minSdk` 28 (API 28) | APK, sideload |
| Android (эмулятор) | Android 9+ | x86_64 | `minSdk` 28 | APK, sideload |
| macOS | macOS 13+ | arm64 (Apple Silicon) | 13.0 | DMG |

Известные ограничения текущего этапа:

* на macOS допускается не более одного full-tunnel; остальные туннели —
  split-tunnel;
* DNS-серверы применяются системно только для основного соединения;
* split-DNS и IPv6 в split-tunnel — вне объёма v1;
* автоматическое обновление приложения и helper'а не реализовано;
* файлы `.ovpn` хранятся без шифрования (осознанное решение, см.
  [`threat-model.md`](threat-model.md));
* на Android система разрешает только один системный VPN — параллельные
  туннели невозможны.
