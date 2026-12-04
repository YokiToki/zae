#!/usr/bin/env bash
#
# Собирает описание релиза ZAE для GitHub Releases из changelog'а.
#
# Описание релиза берётся из `docs/changelog.md`, а не пишется отдельно:
# иначе текст в релизе и в репозитории разъезжаются, и правки попадают
# только в одно из двух мест. Скрипт вырезает раздел текущей версии из
# changelog'а, переписывает относительные ссылки на документацию в
# абсолютные (на странице релиза относительные ссылки не работают) и
# добавляет инструкцию по установке.
#
# Использование:
#   bash tools/release-notes.sh <версия> [файл-вывода]
#
# Версия указывается без префикса `v` (например, `0.1.0`).
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)
CHANGELOG="${REPO_ROOT}/docs/changelog.md"

VERSION="${1:?нужна версия релиза}"

# Префикс `v` в теге не входит в номер версии в changelog'е.
VERSION="${VERSION#v}"

OUTPUT="${2:-${REPO_ROOT}/dist/release-notes-${VERSION}.md}"

REPO_URL="https://github.com/YokiToki/zae"
BRANCH="main"

fail() {
    printf 'ОШИБКА: %s\n' "$*" >&2
    exit 1
}

if [ ! -f "${CHANGELOG}" ]; then
    fail "не найден changelog: ${CHANGELOG}"
fi

mkdir -p "$(dirname -- "${OUTPUT}")"

# Вырезка раздела версии.
#
# Раздел начинается со строки вида `## 0.1.0 — дата` и заканчивается перед
# следующим разделом того же уровня. Заголовок самого раздела не
# переносится: его заменяет заголовок релиза.
SECTION="$(awk -v version="${VERSION}" '
    $0 ~ "^## " version "([^0-9]|$)" { found = 1; next }
    found && $0 ~ "^## " { exit }
    found { print }
' "${CHANGELOG}")"

if [ -z "${SECTION}" ]; then
    fail "в changelog нет раздела для версии ${VERSION}"
fi

# Относительные ссылки на документацию заменяются абсолютными.
NOTES="$(printf '%s\n' "${SECTION}" | sed -E \
    "s|\]\(([a-zA-Z0-9._-]+\.md)\)|](${REPO_URL}/blob/${BRANCH}/docs/\1)|g")"

# Обязательные разделы описания релиза: без них описание неполно.
for heading in "Что нового" "Известные проблемы" "Инструкции по обновлению"; do
    if ! printf '%s\n' "${NOTES}" | grep -qF "### ${heading}"; then
        fail "в описании релиза нет раздела «${heading}»"
    fi
done

# Установка добавляется перед первым разделом changelog'а: сначала описание
# релиза, затем — что нового.
{
    printf '## ZAE v%s\n\n' "${VERSION}"
    printf '%s\n' "${NOTES}" | awk '
        /^### / && ! inserted {
            print "### Установка"
            print ""
            print "**Android TV.** Файл `zae-'"${VERSION}"'-android.apk` устанавливается"
            print "вручную: на устройстве Android TV включите «Установка неизвестных"
            print "приложений». Минимальная версия — Android 9 (minSdk 28)."
            print ""
            print "**macOS (Apple Silicon).** Файл `ZAE-'"${VERSION}"'.dmg`: перетащите"
            print "`ZAE.app` в «Программы». Требования — macOS 13+, архитектура arm64."
            print ""
            print "> Приложение и помощник не подписаны и не нотарифицированы — macOS"
            print "> покажет предупреждение о неподтверждённом разработчике. Для туннелей"
            print "> macOS нужен привилегированный помощник `zae-helper` (файл в составе"
            print "> релиза, не подписан). Рядом с ним лежат установщик"
            print "> `install-helper.sh`, проверка `verify-helper.sh` и шаблон"
            print "> `io.github.yokitoki.zae.plist`:"
            print ""
            print "```bash"
            print "cd ~/Downloads"
            print "sudo ./install-helper.sh --no-build --helper ./zae-helper"
            print "```"
            print ""
            inserted = 1
        }
        { print }
    '
    printf -- '---\n\n'
    printf '### Исходники ядра OpenVPN 3 Core (MPL-2.0)\n\n'
    printf 'Архив `openvpn3-*.tar.gz` содержит исходники ядра OpenVPN 3 Core,\n'
    printf 'список изменений относительно upstream-тега и текст лицензии\n'
    printf 'MPL-2.0. Проект ZAE распространяет ядро под MPL-2.0\n'
    printf '(см. `NOTICE`, раздел 2 и раздел 4).\n\n'
    printf '### Как проверить целостность\n\n'
    printf 'Файл `SHA256SUMS` содержит суммы всех файлов релиза. Проверка:\n\n'
    printf '```\n'
    printf 'shasum -a 256 -c SHA256SUMS   # macOS\n'
    printf 'sha256sum -c SHA256SUMS        # Linux\n'
    printf '```\n'
} > "${OUTPUT}"

printf 'Описание релиза собрано: %s\n' "${OUTPUT}"
printf 'Разделов: %s, строк: %s\n' \
    "$(grep -c '^### ' "${OUTPUT}")" \
    "$(wc -l < "${OUTPUT}" | tr -d ' ')"
