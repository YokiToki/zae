#!/usr/bin/env bash
#
# Сверяет документацию по установке и откату с тем, что действительно
# лежит в репозитории и в скриптах.
#
# Процедура отката — это инструкция для человека в аварийной ситуации:
# здесь важнее всего точность. Если путь переименуют, а документация
# останется прежней, человек выполнит команду, которая ничего не сделает,
# и решит, что откат прошёл.
#
# Проверяется:
#   * пути к файлам репозитория, упомянутые в документации, существуют;
#   * системные пути (помощник, описание launchd, журнал, сокет) совпадают
#     с константами скрипта установки;
#   * флаги скрипта установки, упомянутые в документации, поддерживаются;
#   * путь данных приложения совпадает с тем, что использует код.
#
# Использование:
#   bash tools/check-docs-paths.sh
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)

python3 - "${REPO_ROOT}" <<'PY'
import os
import re
import sys

root = sys.argv[1]

failures = 0


def fail(message):
    global failures
    failures += 1
    print(f"ОШИБКА: {message}", file=sys.stderr)


def read(relative):
    with open(os.path.join(root, relative), encoding="utf-8") as handle:
        return handle.read()


docs = {
    "docs/rollback.md": read("docs/rollback.md"),
    "docs/installation.md": read("docs/installation.md"),
}

install_helper = read("native/scripts/install-helper.sh")

# Константы скрипта установки: путь сокета собирается из двух, поэтому
# литерал в скрипте не найти — значения разворачиваются.
constants = dict(re.findall(r'^readonly\s+(\w+)="([^"]*)"', install_helper, re.MULTILINE))


def expand(value):
    """Разворачивает ссылки на константы вида ${NAME}."""
    for _ in range(5):
        replaced = re.sub(
            r'\$\{(\w+)\}',
            lambda match: constants.get(match.group(1), match.group(0)),
            value,
        )
        if replaced == value:
            break
        value = replaced
    return value

# Пути к файлам репозитория: они должны существовать, иначе инструкция
# отката отсылает к тому, чего нет. Собираются из обычного текста
# документации — блоки команд пропускаются: там встречаются и пути
# артефактов сборки, которых в репозитории нет.
repo_paths = {}
for name, text in docs.items():
    for match in re.findall(
        r'`((?:native|shared|tools|desktopApp|androidApp|docs)/[A-Za-z0-9_./-]*)`',
        text,
    ):
        path = match.rstrip("/")
        if path:
            repo_paths.setdefault(path, name)

for path, name in sorted(repo_paths.items()):
    if os.path.exists(os.path.join(root, path)):
        print(f"  ок   {path}")
    else:
        fail(f"{name} ссылается на несуществующий путь: {path}")

# Системные пути: документация и скрипт установки должны называть одно
# и то же. Часть путей нужна не всем документам: сокет упоминается в
# описании архитектуры и сборки, но не в инструкции по откату.
architecture = read("docs/architecture.md")
build = read("docs/build.md")

system_paths = {
    "путь помощника": ("/Library/PrivilegedHelperTools/zae-helper", None),
    "описание launchd": ("/Library/LaunchDaemons/io.github.yokitoki.zae.plist", None),
    "журнал": ("/var/log/zae-helper.log", None),
    "каталог работы": ("/var/run/zae", None),
    "сокет": ("/var/run/zae/helper.sock", (architecture, build)),
}

for label, (path, extra_docs) in system_paths.items():
    in_script = path in expand(install_helper)
    in_docs = any(path in text for text in docs.values())
    if extra_docs:
        in_docs = in_docs or any(path in text for text in extra_docs)
    if in_script and in_docs:
        print(f"  ок   {label}: {path}")
    elif not in_script:
        fail(f"{label} не совпадает со скриптом установки: {path}")
    else:
        fail(f"{label} не упомянут в документации: {path}")

# Флаги скрипта установки, упомянутые в документации.
supported = set(re.findall(r'^\s+(--[a-z-]+)\)', install_helper, re.MULTILINE))
documented = set()
for text in docs.values():
    documented |= set(re.findall(r'install-helper\.sh\s+(--[a-z-]+)', text))

for flag in sorted(documented):
    if flag in supported:
        print(f"  ок   install-helper.sh поддерживает {flag}")
    else:
        fail(f"документация вызывает install-helper.sh {flag}, но такой опции нет")

# Каталог данных приложения: документация обещает `~/.zae` с базой
# `zae.db` и каталогом `profiles`.
data_directory = read(
    "desktopApp/src/main/kotlin/io/github/yokitoki/zae/desktop/ui/DesktopDataDirectory.kt"
)
main = read("desktopApp/src/main/kotlin/io/github/yokitoki/zae/desktop/Main.kt")

checks = [
    ('каталог данных `~/.zae`', '".zae"' in data_directory),
    ('база `zae.db`', '"zae.db"' in main),
    ('каталог профилей `profiles`', 'File(root, "profiles")' in main),
]
for label, ok in checks:
    if ok:
        print(f"  ок   {label}")
    else:
        fail(f"документация обещает {label}, а код использует другой путь")

# Версия схемы базы: при откате важно знать, сколько миграций применено.
# Неверное число в инструкции приводит к тому, что человек удалит базу
# на ровном месте.
migrations_dir = os.path.join(
    root, "shared/src/commonMain/sqldelight/io/github/yokitoki/zae/shared/db"
)
migrations = sorted(
    name for name in os.listdir(migrations_dir) if name.endswith(".sqm")
)
if not migrations:
    fail("не найдены файлы миграций схемы базы")
else:
    expected = [f"{index}.sqm" for index in range(1, len(migrations) + 1)]
    if migrations == expected:
        print(f"  ок   миграции схемы идут подряд: {migrations[0]} … {migrations[-1]}")
    else:
        fail(f"миграции схемы идут с пропуском: {migrations}")

    # Версия схемы в SQLDelight — число миграций плюс один.
    schema_version = len(migrations) + 1
    for name, text in docs.items():
        mentioned = re.findall(r'миграции\s+`1\.sqm`\s+…\s+`(\d+)\.sqm`', text)
        if not mentioned:
            continue
        for value in mentioned:
            if int(value) == len(migrations):
                print(f"  ок   {name} называет верное число миграций ({value})")
            else:
                fail(
                    f"{name} называет {value} миграций, а в репозитории их {len(migrations)}"
                )

    # Версия схемы: SQLDelight считает её как число миграций плюс
    # один, поэтому расхождение здесь означает расхождение и в базе.
    # В инструкциях по установке и откату все упоминания версии
    # относятся именно к схеме базы.
    for name, text in docs.items():
        for value in sorted(set(re.findall(
            r'(?:верси[яи]{1,2}|схем[ыа])\s+(\d+)(?![.\d])', text
        ))):
            if int(value) == schema_version:
                print(f"  ок   {name} называет верную версию схемы ({value})")
            else:
                fail(
                    f"{name} называет версию схемы {value}, а фактическая — {schema_version}"
                )

print("\nДокументация совпадает с кодом.")
PY
