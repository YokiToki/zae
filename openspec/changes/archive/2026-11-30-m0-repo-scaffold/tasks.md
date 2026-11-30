# Tasks: Каркас репозитория ZAE

## 1. Репозиторий, документация и соглашения

- [x] 1.1 Инициализировать git-репозиторий (ветка `main`), добавить remote `origin` → `git@github.com:YokiToki/zae.git` и выполнить первый коммит; проверить: `git remote -v` показывает URL, `git log --oneline` содержит первый коммит
- [x] 1.2 Добавить `.gitignore` (Gradle, IDE, `local.properties`, сборки CMake `_deps/`, `build/`) и `.editorconfig`; проверить: `git status --porcelain` не показывает артефактов сборки
- [x] 1.3 Добавить `LICENSE` (Apache-2.0), `NOTICE` с указанием лицензии MPL-2.0 ядра OpenVPN 3 Core и обязательства по публикации его исходников, `README.md` (описание, стек, статус этапов, инструкции сборки) и `CONTRIBUTING.md`; проверить: файлы существуют, `NOTICE` явно упоминает MPL-2.0 и `release/3.11.8`
- [x] 1.4 Написать `docs/threat-model.md`: границы доверия привилегированного helper-а (любой процесс того же UID считается доверенным), модель IPC (проверка UID через `getpeereid`, лимиты размера сообщений и конфигов, версионирование протокола), запрет скриптов и внешних путей в `.ovpn`, редакция секретов в логах, осознанный компромисс хранения `.ovpn` без шифрования; проверить: документ содержит разделы «Доверенные стороны», «Границы IPC», «Секреты», «Известные ограничения»
- [x] 1.5 Создать `openspec/project.md` с описанием проекта, стеком, ограничениями и картой этапов M0–M6; проверить: файл содержит разделы «Контекст», «Стек», «Ограничения», «Этапы»
- [x] 1.6 Добавить `docs/architecture.md` со схемой модулей (`shared`, `androidApp`, `desktopApp`, `native`), описанием слоёв и правилом «общий UI + платформенные раскладки»; проверить: документ содержит схему модулей и описание границ commonMain/platformMain

## 2. Gradle-каркас KMP-проекта

- [x] 2.1 Создать `gradle/libs.versions.toml` с кандидатами версий (Kotlin 2.4.21, Compose Multiplatform 1.12.2, AGP 9.3.1, Gradle 9.7.0, coroutines 1.11.0, kotlinx-serialization 1.9.0, Ktor 3.x, SQLDelight 2.x, JmDNS 3.5.x, compose-compiler = версия Kotlin); проверить: файл валиден TOML и содержит секции `[versions]`, `[libraries]`, `[plugins]`
- [x] 2.2 Создать `settings.gradle.kts` (репозитории `google()`, `mavenCentral()`, `gradlePluginPortal()`; подключение модулей `shared`, `androidApp`, `desktopApp`, `native`) и корневой `build.gradle.kts` с объявлением плагинов через alias в режиме `apply false`; проверить: `./gradlew projects` выводит список модулей без ошибки
- [x] 2.3 Создать Gradle wrapper 9.7.0 (`gradle/wrapper/gradle-wrapper.properties`, `gradlew`, `gradlew.bat`) и проверить: `./gradlew --version` печатает Gradle 9.7.0
- [x] 2.4 Создать модуль `shared` (KMP + Compose Multiplatform) с целями `androidTarget`, `jvm("desktop")`, `macosX64`, `macosArm64`, общим `commonMain` и тестовым `commonTest`; проверить: `./gradlew :shared:compileKotlinDesktop` завершается успешно
- [x] 2.5 Создать модуль `androidApp` (Android TV): `com.android.application`, namespace `io.github.yokitoki.zae.tv`, `minSdk 28`, `targetSdk 37`, `compileSdk 37`, leanback-манифест с `CATEGORY_LEANBACK_LAUNCHER`, `android.hardware.touchscreen required=false`, баннер и иконка-заглушка; проверить: `./gradlew :androidApp:assembleDebug` собирает APK
- [x] 2.6 Создать модуль `desktopApp` (macOS): `kotlin-jvm` + Compose Desktop, точка входа `main`, конфигурация `compose.desktop.application` с `mainClass` и `nativeDistributions` (dmg, имя пакета ZAE); проверить: `./gradlew :desktopApp:packageDistributionForCurrentOS` создаёт `.dmg` либо `.app`
- [x] 2.7 Добавить минимальный общий Compose-экран (заголовок и текст) в `shared/commonMain`, подключить его в обеих платформенных точках входа; проверить: `./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS` проходит, минимальное приложение запускается на macOS

## 3. Нативный CMake-проект ядра

- [x] 3.1 Создать `native/CMakeLists.txt` (корневой проект, C++20, опции `USE_MBEDTLS`/`USE_OPENSSL`, подключение `cmake/dependencies.cmake` и подпроектов `core`, `helper`, `jni`) и `native/CMakePresets.json` с пресетами `macos-arm64`, `android-arm64-v8a`, `android-armeabi-v7a`, `android-x86_64`; проверить: `cmake --list-presets` в каталоге `native/` выводит все четыре пресета
- [x] 3.2 Создать toolchain-файлы `native/cmake/toolchains/android.cmake` (NDK, `ANDROID_STL=c++_shared`, `ANDROID_PLATFORM=android-28`) и `native/cmake/toolchains/macos.cmake` (Universal/Apple Silicon, `CMAKE_OSX_DEPLOYMENT_TARGET=13.0`); проверить: пресеты ссылаются на существующие файлы, конфигурация CMake для macOS проходит
- [x] 3.3 Зафиксировать зависимости в `native/deps/versions.cmake`: asio, fmt, jsoncpp, lz4, xxhash, mbedTLS — с URL и SHA256; проверить: каждая запись содержит `URL` и `URL_HASH`, версии зафиксированы конкретными тегами
- [x] 3.4 Создать `native/cmake/Findasio.cmake`, `Findlz4.cmake`, `Findjsoncpp.cmake`, `FindxxHash.cmake` и `native/cmake/dependencies.cmake` с `OVERRIDE_FIND_PACKAGE` и созданием импортированных таргетов `asio::asio`, `lz4::lz4`, `JsonCpp::JsonCpp`; проверить: `cmake -P` не может быть использован — конфигурация `cmake --preset macos-arm64` проходит без ошибок `find_package`
- [x] 3.5 Подключить git-submodule `OpenVPN/openvpn3` на тег `release/3.11.8` в каталог `native/openvpn3` и проверить, что его `CMakeLists.txt` находится на месте; в `.gitmodules` зафиксировать путь и URL; проверить: `git submodule status` показывает нужный коммит, `ls native/openvpn3/CMakeLists.txt` существует
- [x] 3.6 Создать минимальные заглушки `native/core` (заголовок с классами `Session`, `SessionManager`, `EventStream`, `Statistics`, `ConfigValidator`), `native/helper` (заглушка main) и `native/jni` (заглушка JNI-функции) — как точки расширения; проверить: сборка CMake для macOS успешно компилирует `core` и `helper`
- [x] 3.7 Создать Gradle-модуль `native` с задачей `buildNativeMacos` (`Exec` → `cmake --preset macos-arm64` + `cmake --build`) с объявленными входами и выходами; проверить: `./gradlew :native:buildNativeMacos` собирает артефакты нативной сборки

## 4. Спецификационная работа (OpenSpec)

- [x] 4.1 Создать change-проект `m0-repo-scaffold` с полными артефактами `proposal.md`, `design.md`, `tasks.md`; проверить: `openspec validate m0-repo-scaffold --strict` проходит без ошибок
- [x] 4.2 Создать change-проекты `m1-native-feasibility-spike`, `m2-native-platform-integration` с полными артефактами (`proposal.md`, `design.md`, `tasks.md`, дельта-спецификации); проверить: `openspec validate --all --strict` проходит, каждая спецификация содержит `## Purpose` и сценарии с `####`
- [x] 4.3 Создать change-проекты `m3-domain-and-shared-ui`, `m4-platform-ux`, `m5-secure-pairing`, `m6-release` с `proposal.md` и черновым `tasks.md`, помеченным «уточняется по результатам M1»; проверить: `openspec validate --all --strict` проходит для всех семи change
- [x] 4.4 Убедиться, что все артефакты OpenSpec написаны на русском языке, а структурные заголовки и SHALL/MUST — на английском; проверить: выборочная проверка `proposal.md`, `design.md`, `tasks.md` и спецификаций всех change

## 5. Непрерывная интеграция

- [x] 5.1 Добавить `.github/workflows/ci.yml`: задача `validate` (`openspec validate --all --strict`), задача `build` на `ubuntu-latest` (сборка `:androidApp:assembleDebug` и unit-тесты) и задача `build` на `macos-14` (сборка `:native:buildNativeMacos`, `:desktopApp:packageDistributionForCurrentOS`, desktop-тесты); проверить: YAML валиден, все `uses`-экшены закреплены на конкретных версиях
- [x] 5.2 Добавить в CI проверку `openspec validate --all --strict` перед сборкой и кэширование Gradle (`gradle/actions/setup-gradle`); проверить: конфигурация workflow согласована локально через `actionlint` или ручной разбор YAML

## 6. Проверка матрицы совместимости

- [x] 6.1 Выполнить эксперимент с `androidx.tv`: добавить `androidx.tv:tv-material` и `androidx.tv:tv-foundation` в `androidApp`, выполнить `./gradlew :androidApp:dependencies` и `assembleDebug`, зафиксировать фактические версии Compose в дереве зависимостей; проверить: дерево зависимостей получено и вывод сохранён в артефакте M0
- [x] 6.2 Проверить фактическую совместимость выбранной матрицы: `./gradlew build` на текущей машине, отдельно `./gradlew :androidApp:assembleDebug`; при конфликте версий — исправить `libs.versions.toml` и повторить; проверить: `./gradlew build` завершается с кодом 0, фактические версии зафиксированы в `libs.versions.toml` и в `openspec/project.md`
- [x] 6.3 Зафиксировать результат эксперимента с `androidx.tv` (используется / требует собственных компонентов) в `openspec/changes/m0-repo-scaffold/design.md` и в `openspec/project.md`; проверить: решение записано и обосновано
- [x] 6.4 Выполнить итоговую проверку критериев приёмки M0: `openspec validate --all --strict` → 0 ошибок, `./gradlew build` → код 0, APK собирается, native-проект конфигурируется под macOS и под NDK; проверить: команды выполнены с кодом 0, результаты отражены в итоговом сообщении

## 7. Публикация состояния проекта

- [x] 7.1 Выполнить первый push в `YokiToki/zae` (ветка `main`) и проверить, что репозиторий на GitHub содержит каркас; проверить: `gh repo view YokiToki/zae` показывает файлы, `git status` чист
