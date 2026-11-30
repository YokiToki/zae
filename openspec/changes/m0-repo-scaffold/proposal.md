# Proposal: Каркас репозитория ZAE

## Why

Проект ZAE (OpenVPN-клиент для Android TV и macOS) стартует с пустого репозитория. Без зафиксированного каркаса сборки, воспроизводимой нативной сборки ядра OpenVPN 3 Core и матрицы совместимости инструментов дальнейшая разработка превратится в набор несовместимых изменений: KMP, Compose Multiplatform, AGP 9 и JNI/NDK связаны жёсткими требованиями к версиям, а ядро OpenVPN собирается из исходников и требует десятков точных настроек CMake.

Цель M0 — создать инфраструктурную основу, на которой следующие этапы (M1 — технический спайк нативного ядра, M2 — интеграция с платформами, M3–M6 — домен, UX, сопряжение, релиз) смогут выполняться последовательно и проверяемо.

## What Changes

- Инициализируется git-репозиторий с привязкой к `github.com/YokiToki/zae` (ветка `main`).
- Создаётся структура OpenSpec (`openspec/`) с русскоязычной конфигурацией, `project.md` и change-проектами для всех этапов M0–M6.
- Создаётся Gradle-каркас KMP-проекта: `shared` (общий код и Compose UI), `androidApp` (Android TV), `desktopApp` (macOS), `native` (CMake-проект ядра и обвязок).
- Настраивается version catalog (`gradle/libs.versions.toml`) и Gradle wrapper 9.7.0.
- Создаётся CMake-проект в `native/`: корневой `CMakeLists.txt`, `CMakePresets.json` (macOS arm64 и три Android ABI), каталог `cmake/` с собственными `Find*.cmake`-модулями и `OVERRIDE_FIND_PACKAGE`, каталог `deps/` с зафиксированными версиями и SHA256 зависимостей для `FetchContent`.
- Подключается git-submodule `OpenVPN/openvpn3` на тег `release/3.11.8` (лицензия MPL-2.0).
- Фиксируется модель угроз (`docs/threat-model.md`) для привилегированного helper-а на macOS и политика хранения секретов.
- Добавляются юридические и вводные файлы: `LICENSE` (Apache-2.0), `NOTICE`, `README.md`, `CONTRIBUTING.md`, `.gitignore`, `.editorconfig`.
- Настраивается CI (`.github/workflows/ci.yml`): сборка и unit-тесты на `ubuntu-latest`, сборка helper-а и desktop-версии на `macos-14` (arm64), обязательная проверка `openspec validate --all --strict`.

## Capabilities

### New Capabilities

Нет. M0 не меняет поведение системы для пользователя: это инфраструктура, документация и соглашения. Спецификации поведения появятся начиная с M1 (`m1-native-feasibility-spike`) и далее — по мере реализации пользовательских функций.

### Modified Capabilities

Нет — существующих спецификаций пока нет (`openspec list --specs` пуст).

## Impact

- **Новые файлы:** весь каркас репозитория (Gradle, CMake, OpenSpec, docs, CI).
- **Зависимости:** Gradle-плагины (Kotlin Multiplatform 2.4.21, Compose Multiplatform 1.12.2, AGP 9.3.1, Compose Compiler 2.4.21), Compose-библиотеки, kotlinx-coroutines 1.11, kotlinx-serialization 1.9, Ktor 3.x, SQLDelight 2.x, JmDNS 3.5.x; нативные зависимости ядра — asio, fmt, jsoncpp, lz4, xxhash, mbedTLS/OpenSSL (выбор по результатам бенчмарка M1).
- **Инфраструктура:** NDK r28, CMake 3.22+, Ninja; модуль `native` регистрируется как Gradle-модуль, собирающий ядро через CMake.
- **Риск для разработчиков:** версии инструментов зафиксированы как кандидаты и должны быть подтверждены фактической сборкой в рамках M0 — это критерий приёмки этапа, а не предположение.
