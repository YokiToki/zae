# Процесс релиза ZAE

Документ описывает порядок выпуска релиза ZAE: схему версионирования, шаги от
тега до публикации, обязательные проверки, чек-лист и критерии остановки.
Публикация выполняется **только** при зелёных проверках: любой красный
пункт останавливает релиз.

Связанные документы: [`build.md`](build.md), [`packaging.md`](packaging.md),
[`testing.md`](testing.md), [`../NOTICE`](../NOTICE).

---

## 1. Область применения

Релиз ZAE состоит из трёх частей:

| Часть | Артефакт | Платформа |
|---|---|---|
| Приложение | APK (release, без отладочных флагов) | Android TV, `minSdk` 28 |
| Приложение | DMG с `.app` | macOS 13+, Apple Silicon |
| Ядро | исходники OpenVPN 3 Core (`release/3.11.8`, MPL-2.0) | входит в релиз архивом |

Единственный канал публикации — **GitHub Releases** репозитория
`YokiToki/zae`; публикация в Google Play и Mac App Store не предусмотрена.

---

## 2. Схема версионирования

### 2.1. Состав версии

Версия состоит из трёх частей:

| Часть | Источник | Пример | Назначение |
|---|---|---|---|
| Semver | `zae.version` в `gradle.properties` | `0.1.0` | определяет порядок версий и совпадает с тегом релиза (`v0.1.0`) |
| Номер сборки | `zae.build` в `gradle.properties` | `1` | целое число, растёт монотонно; в Android это `versionCode` |
| Короткий хеш коммита | `git rev-parse --short HEAD` | `45dce52` | точный указатель на исходное состояние репозитория |

Полная строка версии, которую видят Gradle-модули:

```
<semver>+<короткий хеш>        # например, 0.1.0+45dce52
```

Метка `+` — стандартный разделитель метаданных сборки в semver: при сравнении
версий метаданные игнорируются, поэтому `0.1.0+45dce52` и `0.1.0+9999999`
считаются одной и той же версией `0.1.0`. Хеш не влияет на порядок версий и
не меняет семантику релиза.

### 2.2. Единый источник версии

Единственный источник версии — `gradle.properties`:

```properties
zae.version=0.1.0
zae.build=1
```

Корневой `build.gradle.kts` читает эти свойства и вычисляет полную версию
один раз, после чего проставляет её **всем** модулям:

```kotlin
allprojects {
    group = "zae"
    version = zaeFullVersion   // "0.1.0+45dce52"
}
```

Поэтому `version` у `:shared`, `:androidApp`, `:desktopApp` и `:native`
совпадает до последнего символа, а расхождение версий между модулями
невозможно по построению.

### 2.3. Правило добавления хеша

Правило простое и предсказуемое:

* хеш доступен (репозиторий git, есть коммит) → версия = `zae.version` +
  `+` + короткий хеш;
* git недоступен (нет `.git`, не установлен `git`, пустой репозиторий) →
  версия = `zae.version`, без суффикса; в выводе `printVersion` хеш
  печатается как `unknown`.

Хеш добавляется **всегда**, независимо от того, совпадает ли `HEAD` с тегом
и есть ли незакоммиченные изменения. Причина: версия должна однозначно
указывать на состояние репозитория, из которого собраны артефакты, и не
менять смысл при появлении «грязного» рабочего дерева. Признак
незакоммиченных изменений проверяется отдельно, до релиза (шаг 3
раздела 3), а не через версию.

Хеш читается через `providers.exec`, поэтому при повторном использовании
конфигурационного кэша Gradle перепроверяет вывод команды `git`: новый
коммит не останется со старым хешем в версии.

### 2.4. Отображение версии на артефакты

| Место | Значение | Пример | Комментарий |
|---|---|---|---|
| `version` всех Gradle-модулей | semver + хеш | `0.1.0+45dce52` | см. §2.2 |
| Тег релиза | `v` + semver | `v0.1.0` | хеш в тег не входит |
| Android `versionName` | semver + хеш | `0.1.0+45dce52` | видно в `aapt dump badging` |
| Android `versionCode` | номер сборки | `1` | растёт от релиза к релизу |
| macOS `packageVersion` | `1.<minor>.<patch>` | `1.1.0` | `jpackage` требует, чтобы первая цифра номера версии была больше нуля, поэтому версии ветки `0.x` выражены так |
| macOS `CFBundleVersion` | semver | `0.1.0` | настоящая версия релиза в `Info.plist` приложения |
| Имя DMG | `ZAE-<semver>.dmg` | `ZAE-0.1.0.dmg` | задача `renameDmg` возвращает образу имя с настоящей semver-версией |
| Имя APK в релизе | `zae-<semver>-android.apk` | `zae-0.1.0-android.apk` | переименование при загрузке в Releases |

Итог: **semver-часть версии везде совпадает с тегом**, а хеш и номер сборки
доступны в версии модулей, в `versionName` APK, в `CFBundleVersion`
приложения macOS и в контрольных суммах артефактов. Единственное отступление
— `CFBundleShortVersionString` в macOS-пакете: он обязан начинаться с 1, это
требование `jpackage`.

### 2.5. Проверка версии

```bash
./gradlew :shared:printVersion
```

Вывод:

```
version=0.1.0+45dce52
semver=0.1.0
build=1
commit=45dce52
tag=v0.1.0
module:androidApp=0.1.0+45dce52
module:desktopApp=0.1.0+45dce52
module:native=0.1.0+45dce52
module:shared=0.1.0+45dce52
```

Задача доступна в каждом модуле (`:shared:printVersion`,
`:androidApp:printVersion`, `:desktopApp:printVersion`, `:native:printVersion`)
и печатает как версию самого модуля, так и версии всех остальных — так
видно, что единый источник работает.

---

## 3. Порядок шагов релиза

Общая схема: **тег → сборка → проверки → публикация**.

Шаги 2–4 выполняет релизный конвейер `.github/workflows/release.yml`:
появление тега `v*` запускает его, и публикация выполняется только после
успешного прохождения всех обязательных проверок. Ниже — что происходит на
каждом шаге; ручное повторение этих шагов нужно только при разборе
неудачного прогона.

### Шаг 0. Подготовка

1. Все изменения внесены и проверены; рабочее дерево чистое:
   ```bash
   git status --porcelain   # пустой вывод
   ```
2. Обновлены `zae.version` и `zae.build` в `gradle.properties`:
   * `zae.version` — новая semver-версия;
   * `zae.build` — следующее целое число (растёт монотонно).
3. Версия согласована с содержимым репозитория:
   ```bash
   ./gradlew :shared:printVersion
   ```
   Значение `semver` должно совпадать с будущим тегом, `build` — быть
   больше предыдущего значения.
4. Подпись релиза на Android подготовлена (см. §4.1), если релиз публикуется
   как подписанный.

### Шаг 1. Тег

1. Создаётся тег `v<semver>` на коммите, из которого собираются артефакты:
   ```bash
   git tag -a v0.1.0 -m "ZAE 0.1.0"
   git push origin v0.1.0
   ```
2. После появления тега `printVersion` печатает хеш того же коммита:
   ```bash
   ./gradlew :shared:printVersion
   # commit=<хеш тега>
   ```
   Если хеш не совпадает с `git rev-parse v0.1.0` — сборка не выполняется:
   тег указывает на другой коммит.

### Шаг 2. Сборка

Собираются все артефакты из чистого состояния репозитория (артефакты
предыдущих сборок удаляются, чтобы в релиз не попали старые файлы):

```bash
./gradlew clean
./gradlew :androidApp:assembleRelease      # APK
./gradlew :desktopApp:packageDistributionForCurrentOS   # DMG
```

Результаты:

* `androidApp/build/outputs/apk/release/androidApp-release.apk`
  (или `androidApp-release-unsigned.apk`, если ключ не задан);
* `desktopApp/build/compose/binaries/main/dmg/ZAE-<semver>.dmg`.

В конвейере ту же сборку выполняют отдельные джобы: `Android APK`,
`macOS DMG` и `Исходники OpenVPN 3 Core (MPL-2.0)`. Каждый передаёт
результат следующему джобу как артефакт прогона, а не как файл в рабочем
каталоге.

### Шаг 3. Проверки

Выполняется полный набор обязательных проверок из раздела 5. Все проверки
должны завершиться с кодом 0. Сборка, прошедшая хотя бы одну красную
проверку, не публикуется: исправление и повторная сборка целиком
(шаги 2–3).

В конвейере проверки — это джобы `Валидация спецификаций`,
`Версия ядра (NOTICE ↔ подмодуль)` и `Нативный слой (macOS, санитайзеры и
стресс-тест)`. Джоб публикации объявляет их зависимостями и выполняется
только при успешном результате всех.

### Шаг 4. Публикация

1. Считаются контрольные суммы (раздел 6).
2. В GitHub Releases создаётся релиз с тегом `v<semver>` и прикрепляются:
   * `zae-<semver>-android.apk`;
   * `ZAE-<semver>.dmg`;
   * `zae-helper` (привилегированный помощник macOS);
   * `install-helper.sh`, `verify-helper.sh`,
     `io.github.yokitoki.zae.plist` (установка и проверка помощника);
   * `openvpn3-release-3.11.8.tar.gz` (исходники ядра, MPL-2.0);
   * `LICENSE`, `NOTICE`;
   * `SHA256SUMS`.
3. В описание релиза вносятся: изменения, известные ограничения, инструкции
   по установке и обновлению, процедура отката.

В конвейере всё это делает джоб `Публикация в GitHub Releases`: он
собирает состав файлов, считает `SHA256SUMS`, проверяет их и загружает всё
в релиз. Описание релиза не пишется вручную — оно собирается из раздела
текущей версии в `docs/changelog.md` скриптом `tools/release-notes.sh`
(см. ниже).

### Шаг 5. После публикации

* Проверяется, что все файлы релиза доступны для скачивания;
* проверяются контрольные суммы скачанных файлов:
  ```bash
  shasum -a 256 -c SHA256SUMS
  ```

---

## 4. Сборка артефактов

### 4.1. Android: релизный APK

```bash
./gradlew :androidApp:assembleRelease
```

Особенности релизной сборки (в `androidApp/build.gradle.kts`):

* `isMinifyEnabled = true` — R8 удаляет неиспользуемый код;
* `isShrinkResources = true` — удаляются неиспользуемые ресурсы;
* `isDebuggable = false` — отладочные флаги в релизной сборке запрещены,
  манифест собирается без `android:debuggable`;
* отладочный манифест (`src/debug/AndroidManifest.xml`) в релизную сборку не
  попадает: получатель E2E-проверок присутствует только в debug-варианте.

Правила R8 лежат в `androidApp/proguard-rules.pro`. Они сохраняют места, где
JVM обращается к коду по имени, а не по прямой ссылке:

* `io.github.yokitoki.zae.tv.native.ZaeNative` — нативный код обращается к
  классу и его статическим методам (`protectSocket`,
  `socketProtectorReady`, `createTunnelInterface`) по имени; без правила
  R8 переименует класс и вызов завершится `UnsatisfiedLinkError`;
* сериализаторы `kotlinx.serialization` и сгенерированные классы SQLDelight.

**Подпись.** Ключ релиза лежит вне репозитория и задаётся переменными
окружения:

| Переменная | Назначение |
|---|---|
| `ZAE_KEYSTORE_PATH` | путь к файлу keystore |
| `ZAE_KEYSTORE_PASSWORD` | пароль к хранилищу |
| `ZAE_KEY_ALIAS` | псевдоним ключа |
| `ZAE_KEY_PASSWORD` | пароль ключа |

```bash
export ZAE_KEYSTORE_PATH="$HOME/.keys/zae-release.jks"
export ZAE_KEYSTORE_PASSWORD='...'
export ZAE_KEY_ALIAS='zae'
export ZAE_KEY_PASSWORD='...'
./gradlew :androidApp:assembleRelease
```

Если переменные не заданы, релизная сборка **не падает**: она собирается без
подписи и даёт `androidApp-release-unsigned.apk`. Публиковать неподписанный
APK нельзя — перед публикацией подпись обязательна. Отладочная подпись для
релизной сборки не используется никогда.

Проверки APK:

```bash
# отладочные флаги отсутствуют
$ANDROID_HOME/build-tools/37.0.0/aapt dump badging \
    androidApp/build/outputs/apk/release/androidApp-release.apk \
    | grep application-debuggable        # вывода быть не должно

# подпись
$ANDROID_HOME/build-tools/37.0.0/apksigner verify --verbose --print-certs <apk>

# выравнивание под 16 КБ страницу памяти (Android 15+)
$ANDROID_HOME/build-tools/37.0.0/zipalign -c -P 16 4 <apk>
```

### 4.2. macOS: DMG

```bash
./gradlew :desktopApp:packageDistributionForCurrentOS   # .dmg для текущей ОС
./gradlew :desktopApp:createDistributable                # только .app
```

* Формат пакета — `TargetFormat.Dmg`; рядом с DMG всегда создаётся `.app`
  в `desktopApp/build/compose/binaries/main/app/ZAE.app/`.
* Целевая платформа — Apple Silicon (`arm64`), минимальная версия macOS 13.
* Отладочные символы в релизную сборку не попадают.
* Номер версии пакета (`CFBundleShortVersionString`) вынужденно начинается с 1:
  `jpackage` отклоняет версии, у которых первая цифра равна нулю, поэтому
  версия ветки `0.x` выражена как `1.<minor>.<patch>` (для `0.1.0` — `1.1.0`).
  Настоящая semver-версия релиза попадает в `CFBundleVersion` и в имя файла
  DMG: задача `renameDmg` (запускается автоматически после `packageDmg`)
  переименовывает `ZAE-1.1.0.dmg` в `ZAE-0.1.0.dmg`, не меняя содержимого.
  Проверить значения можно так:
  ```bash
  /usr/libexec/PlistBuddy -c "Print :CFBundleShortVersionString" \
      desktopApp/build/compose/binaries/main/app/ZAE.app/Contents/Info.plist
  /usr/libexec/PlistBuddy -c "Print :CFBundleVersion" \
      desktopApp/build/compose/binaries/main/app/ZAE.app/Contents/Info.plist
  ```

**Нативный помощник.** Приложение macOS работает через привилегированный
помощник `zae-helper`, который устанавливается отдельно как LaunchDaemon:

```bash
./gradlew :native:buildNativeMacos
sudo native/scripts/install-helper.sh
```

Помощник не входит в `.app`: он устанавливается в
`/Library/PrivilegedHelperTools/zae-helper` и запускается через
`/Library/LaunchDaemons/io.github.yokitoki.zae.plist`. Без установленного
помощника приложение запускается, но туннели не поднимаются — это
требование к установке, а не к сборке.

**DMG и `hdiutil`.** Сборка DMG требует `hdiutil` из Xcode Command Line
Tools и прав на запись в каталог сборки. На машине без `hdiutil` (например,
в контейнере без macOS-инструментов) `.dmg` не создаётся — в этом случае
собирается `.app` (`createDistributable`), а DMG собирается позже на машине
с `hdiutil`.

**Подпись и нотаризация macOS** на текущем этапе не выполняются: об этом
явно сказано в описании релиза. Процедура подписи и нотаризации —
в [`packaging.md`](packaging.md), раздел 4.3.

---

## 5. Обязательные проверки

Перед публикацией выполняются все перечисленные проверки. Любая красная
проверка останавливает релиз.

| # | Проверка | Команда | Критерий «зелёного» |
|---|---|---|---|
| 1 | Спецификации OpenSpec | `openspec validate --all --strict` | код 0, ошибок нет |
| 2 | Модульные тесты | `./gradlew :shared:allTests :desktopApp:test :androidApp:testDebugUnitTest` | код 0, все тесты зелёные |
| 3 | Тесты общего модуля (Compose) | `./gradlew :shared:desktopTest` | код 0 |
| 4 | Нативные тесты с санитизерами | `cmake --preset sanitizers && cmake --build --preset sanitizers && ctest --test-dir build/sanitizers --output-on-failure` | в выводе нет `ERROR: AddressSanitizer` и `runtime error:` |
| 5 | Нативный smoke-тест ядра | `native/build/macos-arm64/core/zae_smoke_test` | «Все проверки пройдены» |
| 6 | Версия релиза | `./gradlew :shared:printVersion` | `semver` совпадает с тегом, версии всех модулей одинаковы |
| 7 | Релизный APK | `./gradlew :androidApp:assembleRelease` | код 0, APK собран |
| 8 | Отладочные флаги в APK | `aapt dump badging <apk> | grep application-debuggable` | вывода нет (не нашлось `application-debuggable`) |
| 9 | Подпись APK | `apksigner verify --verbose --print-certs <apk>` | подпись валидна |
| 10 | Выравнивание APK | `zipalign -c -P 16 4 <apk>` | код 0 |
| 11 | macOS-артефакт | `./gradlew :desktopApp:packageDistributionForCurrentOS` | код 0, создан `ZAE-<semver>.dmg` и `ZAE.app` с исполняемым файлом |
| 12 | Ядро OpenVPN в релизе | `tar -tf openvpn3-release-3.11.8.tar.gz` | архив распаковывается и содержит `CMakeLists.txt` ядра |
| 13 | Контрольные суммы | `shasum -a 256 -c SHA256SUMS` | все файлы совпадают |
| 14 | Рабочее дерево | `git status --porcelain` | пусто (иначе артефакты не соответствуют тегу) |
| 15 | Импорт профиля собранным приложением macOS | `ZAE_DATA_DIR=<временный каталог> "ZAE.app/Contents/MacOS/ZAE" --import <файл .ovpn>` | в базе профилей появилась запись, рядом лежит файл конфигурации |
| 16 | Отказ импорта недопустимой конфигурации | та же команда с файлом, содержащим запрещённую директиву | в базе профилей нет ни одной записи |
| 17 | Длительный прогон | `tools/ovpn-test-server/tests/android-idle-24h.sh <профиль.ovpn> 1440` | туннель остался доступным, счётчики ядра росли, число дескрипторов не росло |

Тесты с санитизерами (п. 4) используют пресет `sanitizers` из
`native/CMakePresets.json`: он включает `-fsanitize=address,undefined`.

Проверки 15 и 16 выполняются в CI джобом «Пакет macOS (DMG)» на собранном
пакете. Каталог данных приложения задаётся переменной окружения
`ZAE_DATA_DIR`: `user.home` на macOS берётся из учётной записи пользователя
и переменной `HOME` не подчиняется, поэтому иначе указать приложению
временный каталог нельзя.

Проверка 17 выполняется вручную и длится 24 часа, поэтому её результат
фиксируется в `docs/release-verification.md` (раздел 4) до начала публикации.

---

## 6. Контрольные суммы SHA-256

Суммы считаются по всем артефактам релиза и кладутся рядом с ними в файл
`SHA256SUMS`:

```bash
cd <каталог с артефактами>
shasum -a 256 \
    zae-0.1.0-android.apk \
    ZAE-0.1.0.dmg \
    zae-helper \
    install-helper.sh \
    verify-helper.sh \
    io.github.yokitoki.zae.plist \
    openvpn3-release-3.11.8.tar.gz \
    LICENSE NOTICE > SHA256SUMS
```

Проверка получателем:

```bash
shasum -a 256 -c SHA256SUMS
```

Файл `SHA256SUMS` прикладывается к релизу в GitHub Releases вместе с
артефактами.

---

## 7. Чек-лист публикации

- [ ] Рабочее дерево чистое, изменения закоммичены.
- [ ] `zae.version` и `zae.build` обновлены в `gradle.properties`.
- [ ] `./gradlew :shared:printVersion` показывает новую версию, одинаковую
      во всех модулях.
- [ ] Тег `v<semver>` создан и указывает на тот же коммит, что и сборка.
- [ ] `openspec validate --all --strict` — без ошибок.
- [ ] `./gradlew :shared:allTests :desktopApp:test :androidApp:testDebugUnitTest`
      — все тесты зелёные.
- [ ] `./gradlew :shared:desktopTest` — зелёные.
- [ ] Нативные тесты с санитизерами (`sanitizers`) — чисто, без
      `ERROR: AddressSanitizer` и `runtime error:`.
- [ ] `native/build/macos-arm64/core/zae_smoke_test` — «Все проверки
      пройдены».
- [ ] `./gradlew :androidApp:assembleRelease` — код 0, APK собран.
- [ ] `aapt dump badging <apk>` — `application-debuggable` отсутствует.
- [ ] `apksigner verify --print-certs <apk>` — подпись валидна.
- [ ] `zipalign -c -P 16 4 <apk>` — код 0.
- [ ] `./gradlew :desktopApp:packageDistributionForCurrentOS` — создан
      `ZAE-<semver>.dmg` и `ZAE.app` с исполняемым файлом.
- [ ] Установщик помощника работает вне дерева репозитория:
      `bash install-helper.sh --dry-run --no-build` в каталоге с
      `zae-helper` и шаблоном `io.github.yokitoki.zae.plist` — пробный
      запуск проходит; с несуществующим `--helper` — отказ с понятной
      причиной.
- [ ] Версия ядра в релизе — `release/3.11.8`, архив исходников собран и
      проверен (`tar -tf`), `NOTICE` содержит точную версию и ссылку на
      исходники.
- [ ] `SHA256SUMS` посчитан и проверен (`shasum -a 256 -c SHA256SUMS`).
- [ ] Описание релиза собрано (`bash tools/release-notes.sh <semver>`) и
      содержит: изменения, известные проблемы, инструкции по установке и
      обновлению, процедуру отката, предупреждение об отсутствии
      подписи/нотаризации macOS.

### Описание релиза

Описание релиза не пишется отдельно: оно собирается из `docs/changelog.md`
скриптом `tools/release-notes.sh`. Скрипт вырезает раздел текущей версии,
переписывает относительные ссылки на документацию в абсолютные (на странице
релиза относительные ссылки не работают), добавляет инструкцию по установке
и проверяет, что все обязательные разделы на месте:

```bash
bash tools/release-notes.sh 0.1.0
```

Если раздел версии в changelog'е отсутствует или в нём не хватает
обязательного раздела, скрипт завершается с ненулевым кодом — публикация
останавливается. Тот же скрипт запускается в релизном workflow: описание
релиза на странице GitHub Releases и в репозитории всегда совпадают.

---

## 8. Критерии остановки

Релиз **не публикуется**, если выполнено хотя бы одно условие:

1. Любая обязательная проверка из раздела 5 завершилась с ненулевым кодом
   или с падением тестов.
2. `openspec validate --all --strict` сообщил об ошибках.
3. Версии модулей разошлись либо `semver` не совпадает с тегом.
4. В APK присутствует `application-debuggable` или релизная сборка собрана с
   отладочной подписью.
5. R8/ProGuard нарушил JNI-мост, сериализаторы или SQLDelight (проверяется
   запуском собранного APK на устройстве).
6. Не собраны артефакты для одной из платформ.
7. В релиз попал артефакт, собранный из нетегового коммита или из
   изменённого рабочего дерева.
8. Контрольные суммы не совпадают или не посчитаны.
9. В релизе нет исходников ядра OpenVPN 3 Core `release/3.11.8` либо
   `NOTICE` не содержит точной версии ядра и ссылки на исходники.
10. macOS-артефакт собран на неподдерживаемой архитектуре (не `arm64`) или
    под macOS ниже 13.
11. Не завершён 24-часовой длительный прогон (п. 17 в разделе 5) либо
    его результат не зафиксирован в `docs/release-verification.md`.

Ожидаемое поведение при срабатывании критерия: релиз отменяется,
исправление вносится в отдельном коммите, после чего **сборка и все
проверки выполняются заново** — публикация запрещена при любом «зелёном»
результате, полученном до исправления.

---

## 9. Откат

* Android: устанавливается предыдущий APK той же подписью
  (`adb install -r`), версия определяется `versionCode` — откат на версию с
  меньшим `versionCode` выполняется удалением текущего APK.
* macOS: DMG предыдущей версии ставится поверх текущего; помощник
  устанавливается заново, если изменился его протокол:
  ```bash
  sudo native/scripts/install-helper.sh --uninstall
  sudo native/scripts/install-helper.sh
  ```
* Данные профилей не удаляются: откат затрагивает только исполняемые файлы.
