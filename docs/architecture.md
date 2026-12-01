# Архитектура ZAE

Документ описывает устройство проекта: слои приложения, границы между общим и
платформенным кодом, нативный слой, контракт движка на Kotlin, модель
безопасности и сборку.

Связанные документы: [`threat-model.md`](threat-model.md),
[`build.md`](build.md), [`testing.md`](testing.md), [`packaging.md`](packaging.md).

---

## 1. Общая картина

```
  shared/commonMain  ── домен · engine API · дизайн-система · переиспользуемый UI
        │ expect/actual
        ├──────────────┬───────────────────────┐
        ▼              ▼                       │
  androidApp     desktopApp                   │
  (Android TV)   (macOS)                      │
        │ JNI            │ IPC (unix socket)   │
        ▼                ▼                    │
  native/jni      native/helper              │
  (libzae.so)     (zae-helper, LaunchDaemon)  │
        └────────┬───────┘                    │
                 ▼                            │
        native/core (zae_core)                │
        Session · SessionManager · ConfigValidator
                 │                            │
                 ▼                            │
        native/openvpn3 (OpenVPN 3 Core, MPL-2.0)
        openvpn::ClientAPI::OpenVPNClient
```

| Слой | Модуль | Язык | Ответственность |
|---|---|---|---|
| Общий | `shared` | Kotlin | домен, engine API, дизайн-система, переиспользуемый UI |
| Android TV | `androidApp` | Kotlin + Compose | платформенный UI, `VpnService`, уведомление, TV-навигация |
| macOS | `desktopApp` | Kotlin + Compose | платформенный UI, окно, интеграция с привилегированным помощником |
| Нативный общий | `native/core` | C++20 | жизненный цикл сессии, валидация конфигурации, события |
| Нативный macOS | `native/helper` | C++20 | LaunchDaemon, IPC, маршруты и DNS |
| Нативный Android | `native/jni` | C++20 | JNI-обвязка, `libzae.so` |
| Ядро | `native/openvpn3` | C++20 | протокол OpenVPN, криптография, транспорт |

### 1.1. Правило разделения общего и платформенного UI

**В `commonMain` находится только переиспользуемое:** дизайн-система (тема,
типографика, отступы, токены), переиспользуемые компоненты (карточка профиля,
индикатор состояния, круглая кнопка подключения с анимацией) и доменный слой.

**Платформенные экраны живут в `androidMain` / `desktopMain`:** Android TV —
крупные отступы, D-pad-навигация, фокус, экранная клавиатура
(`androidx.tv:tv-material`, `androidx.tv:tv-foundation`); macOS — мышь,
menu bar, компактная плотность, несколько туннелей, работа с
привилегированным помощником. Это осознанное решение (D6 в
`openspec/changes/m0-repo-scaffold/design.md`): способы взаимодействия платформ
принципиально различаются, и попытка свести весь UI в `commonMain` приводит к
компромиссу в обе стороны.

---

## 2. Нативный слой

### 2.1. `native/core` — общий слой

Статическая библиотека `zae_core` (`native/core/CMakeLists.txt`):

* `zae::core::Session` — одна VPN-сессия: состояние (`Disconnected` /
  `Connecting` / `Connected` / `Disconnecting` / `Error`), запуск и остановка,
  передача учётных данных и ответа на challenge, счётчики трафика;
* `zae::core::SessionManager` — реестр одновременных сессий: создание,
  остановка одной или всех, снимок состояний для восстановления UI;
* `zae::core::ConfigValidator` — проверка `.ovpn` по allowlist директив
  **до** передачи конфигурации в привилегированный слой, чтобы директивы
  `up`, `down`, `plugin`, `askpass` и ссылки на внешние файлы не доходили
  до ядра.

Публичный C-API не вводится — используются обычные C++ классы; модуль не
зависит от платформенных API.

### 2.2. `native/helper` — привилегированный помощник macOS

Бинарник `zae-helper`; на M2 оформляется как **LaunchDaemon**: исполняемый
файл `/Library/PrivilegedHelperTools/zae-helper`, конфигурация
`/Library/LaunchDaemons/io.github.yokitoki.zae.plist`, IPC-сокет
`/var/run/zae/helper.sock` (права `0660`), запуск через
`launchctl bootstrap system` с автоматическим перезапуском. Помощник отвечает
за маршруты и DNS, которые ядро само применить не может (раздел 6).

### 2.3. `native/jni` — обвязка Android

Собирается в `libzae.so`. Механизм тун-интерфейса: Android создаёт интерфейс
через `VpnService.Builder`, забирает дескриптор через
`ParcelFileDescriptor.detachFd()` и передаёт его в нативный слой
(дескриптор принадлежит нативному коду — `ParcelFileDescriptor` закрывается
без повторного закрытия того же дескриптора) → ядро запрашивает тун через
`TunBuilderBase::tun_builder_establish()` и получает уже готовый дескриптор →
транспортные сокеты защищаются `vpnService.protect(fd)` из JNI-callback'а,
который ядро предоставляет через `socket_protect` (поток ядра присоединяется к
JVM через `AttachCurrentThread`).

События ядра (`CONNECTED`, `DISCONNECTED`, `DYNAMIC_CHALLENGE`, `AUTH_FAILED`,
журнал и статистика по `clock_tick`) нативный слой кодирует в очередь, которую
Kotlin опрашивает фоновой корутиной.

На M2 дополнительно: поток на сессию, безопасная остановка, корректное
владение глобальными ссылками JVM, generation-токен против вызовов callback'а
после уничтожения сессии, кольцевой буфер журнала с обратным давлением.

### 2.4. `native/openvpn3` — ядро

Git-подмодуль `https://github.com/OpenVPN/openvpn3.git`, ветка `released`, тег
`release/3.11.8` (коммит `4f3bdef73245d4ee9e8216c5d65baccc9568f6ef`),
лицензия MPL-2.0 — см. [`../NOTICE`](../NOTICE).

Публичного C-API у ядра нет; единственная точка входа — C++-класс
`openvpn::ClientAPI::OpenVPNClient` (`client/ovpncli.hpp`):

| Метод | Назначение |
|---|---|
| `eval_config()` | разбор и проверка конфигурации, имя профиля, ошибки |
| `provide_creds()` | передача учётных данных и ответа на challenge |
| `connect()` | запуск сессии (блокирует до завершения) |
| `stop()` | остановка сессии |
| `socket_protect()` | защита транспортного сокета от захвата VPN-интерфейсом |
| `connection_info()` | состояние соединения |
| `stats_value()` | счётчики трафика |

Виртуальные обработчики `event()` и `log()` дают поток событий и журнал ядра.
Ядро линкуется статически: `zae_openvpn3_static` (цель `zae_openvpn3` —
object-библиотека с едиными compile definitions `ASIO_STANDALONE`,
`USE_ASIO`, `HAVE_LZ4`, `USE_MBEDTLS`).

---

## 3. Контракт движка на Kotlin

Публичный API общего модуля; идентификаторы и имена API — на английском.

```kotlin
@JvmInline value class SessionId(val raw: String)
@JvmInline value class ProfileId(val raw: String)

data class TunnelSession(val id: SessionId, val profileId: ProfileId, val state: TunnelState,
    val stats: TrafficStats?, val authChallenge: AuthChallenge?, val label: String)

interface VpnEngine {
    val sessions: StateFlow<List<TunnelSession>>
    val events: SharedFlow<EngineEvent>
    suspend fun connect(profileId: ProfileId, credentials: Credentials? = null): SessionId
    suspend fun disconnect(sessionId: SessionId)
    suspend fun respondToAuth(sessionId: SessionId, response: AuthResponse)
    suspend fun cancelAuth(sessionId: SessionId)
    fun logs(sessionId: SessionId): Flow<VpnLogLine>
    suspend fun restoreState(): List<TunnelSession>
}

expect fun createEngine(ctx: EngineContext): VpnEngine
```

Свойства контракта:

* `sessions` — реактивный снимок всех сессий, источник истины для UI;
* `events` — поток событий движка (`EngineEvent`): смена состояния, запрос
  аутентификации, ошибка, статистика;
* `connect` — `suspend`, возвращает `SessionId`; может завершиться запросом
  аутентификации, который приходит через `events` и `TunnelSession.authChallenge`;
* `respondToAuth` / `cancelAuth` — ответ на challenge и явная отмена;
* `logs` — потоковое чтение журнала сессии (`Flow<VpnLogLine>`) без
  неограниченной очереди; `restoreState` — восстановление состояния UI после
  перезапуска приложения;
* `expect fun createEngine(ctx: EngineContext)` — на Android реализация
  работает поверх JNI и `VpnService`, на macOS — поверх IPC с помощником.

Модель `expect/actual` выбрана потому, что платформы принципиально различаются
механизмом туннеля (системный `VpnService` против `utun` + `route`/`ifconfig`),
но не различаются семантикой сессий.

---

## 4. Модель безопасности macOS

Модель ниже — проектное решение, зафиксированное в
`openspec/changes/m2-native-platform-integration/design.md`; реализация
LaunchDaemon и IPC-сервера относится к этапу M2. На этапе M1 `zae-helper`
уже умеет поднимать сессии ядра (`--connect`), снимать маршруты и DNS при
отключении, отклонять конфликтующий второй full-tunnel и печатать состояние
сети (`--network-state`); проверка конфигураций работает через
`ConfigValidator`.

```
  приложение (user)                     zae-helper (root, LaunchDaemon)
        │ connect() → getpeereid() → UID? │
        │◄─────── рукопожатие, версия 1 ───►│
        │──────── кадр: connect(profile) ───►│
        │◄─────── события, статистика ──────►│
```

* **Авторизация.** При установке помощника фиксируется UID разрешённого
  пользователя; каждое подключение к сокету проверяется через `getpeereid()`,
  чужие подключения отклоняются до передачи данных. Любой процесс того же
  пользователя считается доверенным — осознанное упрощение v1.
* **Версионирование протокола.** Рукопожатие начинается с номера версии;
  несовместимые версии отклоняются до разбора команд.
* **Ограничения размеров.** Предельный размер сообщения — 256 KiB,
  конфигурации — 128 KiB; превышение отклоняется.
* **Allowlist директив.** Конфигурация проверяется до передачи в помощник;
  `up` / `down` / `route-up` / `plugin` / `askpass` запрещены.
* **Редакция секретов.** Пароли, токены и ключи исключаются из журналов,
  IPC-ответов и аудит-лога.

Ограничения модели и остаточные риски — в
[`threat-model.md`](threat-model.md).

---

## 5. Модель Android

* Один системный VPN — ограничение платформы: `VpnService.Builder` создаёт
  единственный туннель, параллельные туннели на Android невозможны.
* Соединение живёт в **foreground-сервисе** с постоянным уведомлением и не
  зависит от жизненного цикла Activity: закрытие интерфейса не обрывает
  сессию.
* `protect()` защищает транспортные сокеты от заворачивания в собственный
  туннель; `detachFd()` передаёт дескриптор тун-интерфейса нативному коду;
  `onRevoke()` обрабатывает отзыв VPN в системных настройках — сессия
  останавливается, ресурсы освобождаются.
* **Kill switch** — `VpnService.Builder.setBlocking(true)`: при разрыве
  соединения тун-интерфейс остаётся поднятым, исходящий трафик блокируется.
* **Защита от утечки DNS** — DNS-запросы направляются на DNS-серверы туннеля,
  системный резолвер не используется, пока VPN активен.
* Переподключение при смене сети — через `ConnectivityManager` (network
  callback) с ограничением частоты попыток (экспоненциальная задержка и
  жёсткий предел).

---

## 6. Сетевой слой macOS и параллельные туннели

Ядро само поднимает `utun`-интерфейс (`openvpn/tun/mac/utun.hpp`), но
маршруты и DNS применяет командами `/sbin/route` и `/sbin/ifconfig` — то
есть операциями, требующими прав root. Отсюда необходимость привилегированного
помощника.

Владельцы сетевого состояния: `RouteManager` (маршруты), `DnsManager`
(DNS-серверы туннеля) и `NetworkStateReconciler` — единый владелец, который
делает снимок исходного состояния перед первым изменением, восстанавливает
его после сбоя и снимает «только свои» ресурсы. Каждый маршрут и DNS-сервер
помечен владельцем-сессией; глобальная очистка запрещена, конфликт маршрутов
фиксируется в аудит-логе и не приводит к снятию чужих маршрутов.

Параллельные туннели:

* несколько одновременных `TunnelSession`, у каждой свой `SessionId`, профиль,
  состояние и статистика;
* **не более одного full-tunnel**: маршрут по умолчанию может принадлежать
  только одному туннелю, остальные — split-tunnel с собственными маршрутами;
* **детерминированный отказ** при попытке поднять второй full-tunnel — сразу и
  с явным сообщением, а не «побеждает последний подключившийся»;
* **транспорт всех туннелей обходит VPN**: сокеты OpenVPN защищены через
  `socket_protect` и не заворачиваются в туннель;
* **DNS дополнительных туннелей не применяется системно**: в v1 DNS применяется
  только для основного соединения, split-DNS вне объёма v1;
* **IPv6**: в full-tunnel блокируется (ни в туннель, ни в обход) — исключает
  утечку метаданных; в split-tunnel пропускается по явному решению пользователя.

Ограничение «один full-tunnel» — осознанный минимум: полноценное разрешение
конфликтов (приоритеты, per-route выбор туннеля) выходит за рамки v1.

### 6.1. Применение DNS на macOS

Ядро OpenVPN 3 разбирает push-опции сервера, а платформенный адаптер
применяет полученные настройки к операционной системе. Ядро не правит DNS
само: перед подъёмом туннеля ZAE забирает адреса DNS из `TunBuilderCapture`
и очищает их (`reset_dns_options`), чтобы штатный механизм ядра (`MacDNS`)
не трогал систему. Применяет DNS платформенный адаптер — ZAE.

Штатный механизм ядра (`MacDNS`) на macOS 27 непригоден по двум причинам:

1. Он пишет адреса в динамическое хранилище
   (`Setup:/Network/Service/<uuid>/DNS`), и система такую запись откатывает —
   эффективный DNS не меняется.
2. Он сохраняет прежние настройки в служебных ключах
   `OpenVPNConnectOrig*`, а при разрыве (`resetdns`) удаляет
   `ServerAddresses` — то есть стирает системный DNS целиком. На машине,
   где уже установлен OpenVPN Connect, его `ovpnagent` работает с теми же
   ключами, поэтому ZAE удаляет их до подъёма туннеля и после снятия.

Поэтому ZAE применяет DNS через конфигурацию primary-сетевого сервиса
(SystemConfiguration): адреса кладутся в протокол
`kSCNetworkProtocolTypeDNS` сервиса, и система применяет их сразу — так же,
как это делает `networksetup -setdnsservers`.

Безопасность DNS — обязательное требование: система не должна остаться без
работающего резолвера ни при каком сценарии. Поэтому применяются:

| Механизм | Назначение |
|---|---|
| Запасные резолверы | К адресам туннеля добавляются прежние системные: если резолвер туннеля недоступен, имена разрешаются по-прежнему |
| Проверка записи | После записи адреса читаются обратно: молчаливая неудача оставляла бы в конфигурации недостижимые адреса |
| Сторожевой поток | Каждые 10 секунд проверяется, что применённые адреса на месте; если система их сбросила — адреса возвращаются |
| Файл состояния | Исходные настройки переживают аварийное завершение; помощник возвращает их при следующем запуске |
| `ensureFunctional` | После снятия туннеля проверяется фактическое разрешение имени; если система без DNS — адреса возвращаются немедленно |
| Порядок снятия | Сначала снимается туннель (`resetdns` ядра стирает адреса), затем применяется восстановление |

| Аспект | Решение |
|---|---|
| Модуль | `native/core/mac_dns.cpp`, цель `zae_mac_dns` |
| Интеграция с ядром | без патчей: макрос `USE_TUN_BUILDER` (определение компиляции) — ядро отдаёт разобранные настройки адаптеру через `TunBuilderBase` |
| Восстановление | при разрыве сессии; после аварийного завершения — при следующем запуске помощника |
| Запасной путь | `networksetup -setdnsservers`, если `SCPreferences` недоступен или занят другим процессом |
| Владелец | только основная сессия; остальные получают `pull-filter ignore "dhcp-option DNS"` |

---

## 7. Сборка нативного слоя

| Аспект | Решение |
|---|---|
| Источник правды | CMake; Gradle — оркестратор: Android через `externalNativeBuild` (AGP), macOS через задачу `Exec` (`:native:buildNativeMacos`) |
| Пресеты | `macos-arm64`, `macos-arm64-openssl`, `android-arm64-v8a`, `android-armeabi-v7a`, `android-x86_64`; toolchain-файлы в `native/cmake/toolchains/` |
| Зависимости | `FetchContent` с зафиксированными URL и SHA256 (`native/deps/versions.cmake`): asio 1.24.0, lz4 1.8.3, mbedTLS 2.28.4, jsoncpp 1.9.6, xxHash 0.8.0 |
| Find-модули | `native/cmake/Findasio.cmake`, `Findlz4.cmake`, `Findjsoncpp.cmake`, `FindxxHash.cmake`, `FindmbedTLS.cmake` — экспортируют таргеты с именами, которые ожидает ядро (`asio::asio`, `lz4::lz4`, `JsonCpp::JsonCpp`, `mbedTLS::mbedTLS`) |
| Патчи asio | `native/cmake/apply_asio_patches.cmake` — ядру нужна пропатченная asio (`native/openvpn3/deps/asio/patches`) |
| Отклонение от upstream | jsoncpp **1.9.6** вместо 1.8.4: версия 1.8.4 жёстко включает `-Werror=conversion` и не собирается современными компиляторами (AppleClang 21); изменение API-совместимо |
| Крипто-backend | параметр CMake: `USE_MBEDTLS=ON` (по умолчанию) или `USE_OPENSSL=ON`; включать оба запрещено |

---

## 8. Сборка Gradle

| Параметр | Значение |
|---|---|
| Gradle / Kotlin | 9.7.0 (wrapper) / 2.4.21 |
| Compose Multiplatform / AGP | 1.12.2 / 9.3.1 |
| Модули | `shared` (KMP: `android` + `jvm("desktop")`), `androidApp`, `desktopApp`, `native` |
| Android | `compileSdk`/`targetSdk` 37, `minSdk` 28, `androidx.tv:tv-material` 1.1.0, `androidx.tv:tv-foundation` 1.0.0 |
| Прочие библиотеки | coroutines 1.11.0, serialization 1.9.0, Ktor 3.2.0, SQLDelight 2.1.0, JmDNS 3.5.10 |
| Модуль `native` | не содержит JVM-кода — только оркестрирует нативную сборку |

Все версии фиксируются в version catalog `gradle/libs.versions.toml`.
