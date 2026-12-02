# Нативный слой ZAE

Нативный слой ZAE — это ядро OpenVPN 3 Core, общий слой жизненного цикла
сессии (`native/core`), привилегированный помощник macOS (`native/helper`),
защищённый IPC-протокол (`native/ipc`), JNI-обвязка для Android (`native/jni`)
и инструменты качества: стресс-тест (`native/stress`) и бенчмарк
крипто-бэкенда (`native/bench`).

Сборка нативного слоя не зависит от Gradle: CMake — единственный источник
правды, Gradle только запускает CMake и кэширует результат.

---

## 1. Требования

| Компонент | Версия / требование |
|---|---|
| CMake | ≥ 3.22 (пресеты используют schema `version 6`) |
| Компилятор | Clang из Xcode Command Line Tools (Apple Silicon) |
| Подмодуль ядра | `git submodule update --init --recursive` |

Проверка готовности:

```bash
git submodule update --init --recursive
ls native/openvpn3/CMakeLists.txt   # файл должен существовать
```

---

## 2. Обычная сборка

Пресеты описаны в `native/CMakePresets.json`. Каждый пресет использует
собственный каталог сборки `native/build/<имя пресета>`, поэтому сборки
не мешают друг другу.

| Пресет | Назначение |
|---|---|
| `macos-arm64` | macOS (Apple Silicon), крипто-бэкенд mbedTLS — основной |
| `macos-arm64-openssl` | macOS (Apple Silicon), крипто-бэкенд OpenSSL |
| `android-arm64-v8a` | Android arm64-v8a |
| `android-armeabi-v7a` | Android armeabi-v7a |
| `android-x86_64` | Android x86_64 |
| `sanitizers` | macOS (Apple Silicon) с AddressSanitizer и UndefinedBehaviorSanitizer |

Сборка macOS-варианта:

```bash
cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64
```

То же самое через Gradle (используется в CI и при сборке приложения):

```bash
./gradlew :native:buildNativeMacos
```

Задача Gradle работает только с пресетом `macos-arm64` и каталогом
`native/build/macos-arm64`: остальные пресеты (в том числе `sanitizers`) её
не затрагивают.

---

## 3. Санитайзерная сборка

Пресет `sanitizers` собирает нативный слой с санитайзерами адресов
(AddressSanitizer) и неопределённого поведения (UndefinedBehaviorSanitizer):

* флаги компиляции — `-fsanitize=address,undefined -fno-omit-frame-pointer`
  (флаги линковки — `-fsanitize=address,undefined`);
* тип сборки — `RelWithDebInfo`, чтобы в отчёте санитайзера были имена
  функций и строки;
* каталог сборки — `native/build/sanitizers`, он не пересекается с
  `native/build/macos-arm64`.

Команды:

```bash
cd native
cmake --preset sanitizers
cmake --build --preset sanitizers
ctest --test-dir build/sanitizers --output-on-failure
```

Проверка, что в сборке есть тестовые таргеты:

```bash
cmake --build build/sanitizers --target help | head -50
```

> Ядро OpenVPN 3 Core собирается из исходников и выдаёт предупреждения
> компилятора (например, об устаревшем `std::is_pod` в `openvpn/common/hash.hpp`).
> Предупреждения ядра не ломают сборку: для цели `zae_openvpn3` в
> `native/core/CMakeLists.txt` включён флаг `-w`.

Полезные переменные окружения при прогоне тестов с санитайзерами:

```bash
export ASAN_OPTIONS=detect_leaks=0:abort_on_error=1
export UBSAN_OPTIONS=print_stacktrace=1:halt_on_error=1
```

* `halt_on_error=1` — UBSan завершает процесс на первом нарушении, поэтому
  пайплайн падает с ненулевым кодом возврата;
* `abort_on_error=1` — то же для ASan;
* `detect_leaks=0` — на macOS детектор утечек LeakSanitizer недоступен, а
  сам AddressSanitizer всё равно проверяет доступы к памяти.

---

## 4. Тесты

Все нативные тесты запускаются через `ctest`:

```bash
ctest --test-dir native/build/macos-arm64 --output-on-failure   # обычная сборка
ctest --test-dir native/build/sanitizers --output-on-failure    # сборка с санитайзерами
```

| Тест | Что проверяет |
|---|---|
| `native_smoke` | разбор профиля ядром, allowlist директив, слой сессий (`native/core/smoke_test.cpp`) |
| `native_stress` | 100 циклов подключения и отключения, отсутствие утечек (`native/stress/stress_test.cpp`) |
| `ipc_*` | защищённый IPC-протокол (`native/ipc/`) |

---

## 5. Стресс-тест

### 5.1. Зачем он нужен

Стресс-тест выполняет 100 последовательных циклов подключения и отключения и
следит за двумя показателями процесса:

* число открытых файловых дескрипторов;
* объём резидентной памяти (RSS).

Оба показателя сравниваются с состоянием **до первого цикла**: утечка
проявила бы себя как устойчивый рост, который не компенсируется закрытием
других ресурсов.

### 5.2. Как собрать и запустить

Тест живёт в отдельном каталоге `native/stress` и включается в сборку
нативного слоя строкой в `native/CMakeLists.txt`:

```cmake
# Стресс-тест нативного слоя: 100 циклов подключения и отключения.
add_subdirectory(stress)
```

Строка должна идти **после** `add_subdirectory(core)`: тест использует цели
`zae_core`, `zae_openvpn3_static` и `zae_mac_dns`.

После этого стресс-тест доступен как обычный тест `ctest`:

```bash
cd native
cmake --preset macos-arm64
cmake --build --preset macos-arm64
ctest --test-dir build/macos-arm64 -R native_stress --output-on-failure
```

Пока строка не добавлена, каталог можно собрать автономно — отдельным
проектом, без правок чужих файлов:

```bash
cmake -S native/stress -B /tmp/zae-stress-build
cmake --build /tmp/zae-stress-build --target zae_stress_test
ctest --test-dir /tmp/zae-stress-build -R native_stress --output-on-failure
```

Автономная сборка переиспользует уже скачанные зависимости из
`native/build/macos-arm64/_deps` (если этот каталог существует) — повторная
загрузка asio, lz4, jsoncpp, xxHash и mbedTLS не требуется. Каталог с
зависимостями можно задать явно:

```bash
cmake -S native/stress -B /tmp/zae-stress-build \
  -DZAE_STRESS_REUSE_DEPS_DIR=/путь/к/native/build/macos-arm64/_deps
```

Тот же приём позволяет собрать стресс-тест с санитайзерами:

```bash
cmake -S native/stress -B /tmp/zae-stress-asan \
  -DCMAKE_BUILD_TYPE=RelWithDebInfo \
  -DCMAKE_C_FLAGS="-fsanitize=address,undefined -fno-omit-frame-pointer" \
  -DCMAKE_CXX_FLAGS="-fsanitize=address,undefined -fno-omit-frame-pointer" \
  -DCMAKE_EXE_LINKER_FLAGS="-fsanitize=address,undefined"
cmake --build /tmp/zae-stress-asan --target zae_stress_test
ASAN_OPTIONS=detect_leaks=0 UBSAN_OPTIONS=halt_on_error=1 \
  /tmp/zae-stress-asan/zae_stress_test
```

### 5.3. Режимы работы и параметры

| Переменная окружения | Назначение |
|---|---|
| `ZAE_STRESS_PROFILE` | путь к `.ovpn`-профилю тестового сервера OpenVPN |
| `ZAE_STRESS_SERVER` | адрес сервера в виде `host:port` (перекрывает `remote` из профиля) |
| `ZAE_STRESS_USERNAME` / `ZAE_STRESS_PASSWORD` | учётные данные для аутентификации |
| `ZAE_STRESS_CYCLES` | число циклов (по умолчанию 100) |
| `ZAE_STRESS_MAX_RSS_GROWTH` | допустимый прирост памяти в байтах (по умолчанию зависит от сборки) |
| `ZAE_STRESS_VERBOSE` | `1` — печатать все события сессии (диагностика) |

**Тестовый сервер доступен.** Если задан `ZAE_STRESS_PROFILE`, профиль читается,
из него берётся директива `remote`, и доступность адреса проверяется
установлением TCP-соединения. Если сервер отвечает, циклы идут к нему.

**Тестовый сервер недоступен.** Тест не падает: он печатает, по какой
причине сервер недоступен, прямо сообщает, что сетевая часть пропущена, и
выполняет циклы против локального TCP-сервера на loopback. Локальный сервер
принимает соединение и сразу закрывает его, поэтому цикл проходит полный
путь «подключение → обрыв транспорта → отключение», но внешняя сеть и права
root не требуются.

Пример вывода в этом режиме:

```
[ИНФО] Тестовый сервер недоступен: профиль тестового сервера не задан (ZAE_STRESS_PROFILE).
[ИНФО] Сетевая часть теста пропущена. Выполняются циклы против локального TCP-сервера на loopback: внешняя сеть и права root не требуются.
[ИНФО] Локальный сервер слушает 127.0.0.1:56003 и закрывает каждое соединение сразу: цикл проходит путь «подключение → обрыв транспорта → отключение»
```

### 5.4. Как измеряются показатели

Модуль `native/stress/resource_probe.cpp` измеряет показатели без внешних
утилит (`lsof`, `ps`): запуск процессов на каждом замере добавлял бы
собственные дескрипторы и делал бы измерение шумным.

| Платформа | Файловые дескрипторы | Резидентная память |
|---|---|---|
| macOS | `proc_pidinfo(getpid(), PROC_PIDLISTFDS, …)` из `libproc`: первый вызов сообщает размер буфера под список дескрипторов, второй записывает записи `struct proc_fdinfo` и возвращает объём записанных **в байтах**, поэтому число дескрипторов получается делением на `sizeof(struct proc_fdinfo)` | `task_info(mach_task_self(), MACH_TASK_BASIC_INFO, …)`, поле `resident_size` |
| Linux | подсчёт записей в `/proc/self/fd` | второе поле `/proc/self/statm` (число резидентных страниц) × размер страницы |

### 5.5. Правила допустимых отклонений

Проверка выполняется по состоянию до первого цикла.

| Показатель | Порог | Обоснование |
|---|---|---|
| Открытые файловые дескрипторы | рост не более **+4** | процесс может лениво открыть несколько служебных дескрипторов (сокет резолвера, `/dev/urandom`). Утечка одного дескриптора на цикл дала бы +100 и была бы поймана с большим запасом |
| Резидентная память (обычная сборка) | рост не более **16 МиБ** | первые циклы поднимают ленивые аллокации (буферы ядра, арена аллокатора), после чего рост прекращается. Утечка даже небольшого объекта сессии на каждом из 100 циклов превысила бы порог |
| Резидентная память (сборка с AddressSanitizer) | рост не более **256 МиБ** | карантин AddressSanitizer удерживает освобождённые блоки до 256 МиБ и возвращает их операционной системе не сразу, поэтому линейный рост RSS в санитайзерной сборке — нормальное поведение санитайзера. Настоящие утечки там ловит сам AddressSanitizer (на Linux — ещё и LeakSanitizer) |
| Файловые дескрипторы во второй половине серии | рост не более **+4** | медленная утечка не видна по итоговому значению, если её компенсирует чьё-то закрытие, поэтому вторая половина серии сравнивается со своей серединой |

Порог по памяти переопределяется переменной окружения
`ZAE_STRESS_MAX_RSS_GROWTH` (в байтах).

Тест считается проваленным, если любой порог превышен или хотя бы один цикл
завершился по таймауту (таймаут означает, что сессия не отпустила ресурсы и
не завершилась).

---

## 6. CI

`.github/workflows/ci.yml`:

* джоб `native-macos` — обычная сборка `macos-arm64` и прогон всех тестов,
  затем сборка пресетом `sanitizers`, прогон тестов с
  санитайзерами (`UBSAN_OPTIONS=halt_on_error=1`, `ASAN_OPTIONS=abort_on_error=1`)
  и стресс-теста (`ctest -R native_stress --no-tests=error`). Любое нарушение
  санитайзера или ненулевой код возврата теста останавливает пайплайн; флаг
  `--no-tests=error` превращает отсутствие стресс-теста (то есть незабытую
  строку `add_subdirectory(stress)`) в ошибку шага. Обычная сборка и сборка
  под санитайзерами объединены в один job: пул macos-15 выдаёт три раннера
  одновременно, а запросов на macOS было четыре, и лишние ждали раннер по
  пятнадцать минут;
* джоб `native-android` — сборка Android-варианта;
* джоб `macos-package` — сборка DMG и проверка самого пакета: минимальная
  версия системы, ключи доступа к локальной сети, наличие модуля `java.sql`
  в runtime и фактический запуск собранного приложения. Джоб идёт на раннере
  `macos-15-intel`: это отдельный пул машин, и насыщение пула arm64 не
  отменяет проверку. Нативный слой собирается только под arm64, а пакет
  приложения — обычная JVM-программа, поэтому его состав и запуск
  проверяются на Intel без потери смысла проверок.

Локальная задача `./gradlew :native:buildNativeMacos` использует только
пресет `macos-arm64` и на санитайзерный джоб не влияет.
