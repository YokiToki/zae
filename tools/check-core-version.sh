#!/usr/bin/env bash
#
# Проверка согласованности версии ядра OpenVPN 3 Core:
#   фактическое состояние подмодуля native/openvpn3  ↔  версия, указанная
#   в NOTICE проекта.
#
# Скрипт падает с кодом 1, если:
#   * подмодуль не инициализирован;
#   * в NOTICE не удалось найти тег или коммит ядра;
#   * в NOTICE указаны разные значения тега/коммита;
#   * версия в NOTICE не совпадает с состоянием подмодуля.
#
# Использование:
#   bash tools/check-core-version.sh
#
# Путь к NOTICE можно переопределить переменной окружения ZAE_NOTICE_FILE —
# это нужно для тестов (подмена версии на копии NOTICE в temp-каталоге):
#   ZAE_NOTICE_FILE=/tmp/NOTICE.test bash tools/check-core-version.sh
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)
SUBMODULE_DIR="${REPO_ROOT}/native/openvpn3"
NOTICE_FILE="${ZAE_NOTICE_FILE:-${REPO_ROOT}/NOTICE}"

fail() {
    printf 'ОШИБКА: %s\n' "$*" >&2
    exit 1
}

# --- 1. Подмодуль ---------------------------------------------------------

if [ ! -e "${SUBMODULE_DIR}/.git" ]; then
    fail "подмодуль native/openvpn3 не инициализирован.
    Инициализируйте его командой:
        git submodule update --init --recursive"
fi

if ! git -C "${SUBMODULE_DIR}" rev-parse --verify HEAD >/dev/null 2>&1; then
    fail "не удалось определить HEAD подмодуля native/openvpn3.
    Инициализируйте его командой:
        git submodule update --init --recursive"
fi

if [ ! -f "${NOTICE_FILE}" ]; then
    fail "файл NOTICE не найден по пути: ${NOTICE_FILE}"
fi

# Теги подмодуля нужны для определения версии ядра. При неглубоком клонировании
# (например, в CI) теги могут отсутствовать — в этом случае пытаемся их
# получить.
fetch_submodule_tags() {
    git -C "${SUBMODULE_DIR}" fetch --tags --force --quiet origin >/dev/null 2>&1 \
        || git -C "${SUBMODULE_DIR}" fetch --tags --force --quiet --unshallow origin >/dev/null 2>&1 \
        || true
}

ACTUAL_COMMIT=$(git -C "${SUBMODULE_DIR}" rev-parse HEAD)
ACTUAL_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --abbrev=0 "${ACTUAL_COMMIT}" 2>/dev/null || true)
ACTUAL_EXACT_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --exact-match "${ACTUAL_COMMIT}" 2>/dev/null || true)

if [ -z "${ACTUAL_TAG}" ] || [ -z "${ACTUAL_EXACT_TAG}" ]; then
    fetch_submodule_tags
    ACTUAL_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --abbrev=0 "${ACTUAL_COMMIT}" 2>/dev/null || true)
    ACTUAL_EXACT_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --exact-match "${ACTUAL_COMMIT}" 2>/dev/null || true)
fi

if [ -z "${ACTUAL_TAG}" ]; then
    fail "в подмодуле native/openvpn3 не найдено ни одного тега —
    невозможно сопоставить версию ядра с NOTICE.
    Получите теги командой:
        git -C native/openvpn3 fetch --tags --force origin"
fi

# --- 3. Ожидаемая версия из NOTICE ----------------------------------------

# Значения встречаются в NOTICE в двух видах:
#   * таблица в разделе 2:  «Тег:    release/3.11.8», «Коммит: 4f3bdef…»;
#   * текст в разделе 4:     «на теге `release/3.11.8` (коммит `4f3bdef…`)».
# Для надёжности собираем оба варианта и требуем, чтобы все найденные
# значения совпадали между собой.

NOTICE_FLAT=$(tr '\n' ' ' < "${NOTICE_FILE}")

TAGS=$( {
    grep -E '^[[:space:]]*Тег:' "${NOTICE_FILE}" \
        | sed -E 's/^[[:space:]]*Тег:[[:space:]]*//' \
        | sed -E 's/[[:space:]]+$//' || true
    printf '%s' "${NOTICE_FLAT}" \
        | grep -oE 'на теге `[^`]+`' \
        | sed -E 's/.*`([^`]*)`/\1/' || true
} | grep -v '^$' | sort -u )

COMMITS=$( {
    grep -E '^[[:space:]]*Коммит:' "${NOTICE_FILE}" \
        | sed -E 's/^[[:space:]]*Коммит:[[:space:]]*//' \
        | sed -E 's/[[:space:]]+$//' || true
    printf '%s' "${NOTICE_FLAT}" \
        | grep -oE 'коммит `[^`]+`' \
        | sed -E 's/.*`([^`]*)`/\1/' || true
} | grep -v '^$' | sort -u )

if [ -z "${TAGS}" ]; then
    fail "в файле ${NOTICE_FILE} не найден тег версии ядра OpenVPN 3 Core.
    Ожидается строка вида «Тег:           release/3.11.8»."
fi

if [ -z "${COMMITS}" ]; then
    fail "в файле ${NOTICE_FILE} не найден коммит версии ядра OpenVPN 3 Core.
    Ожидается строка вида «Коммит:        4f3bdef73245d4ee9e8216c5d65baccc9568f6ef»."
fi

TAG_COUNT=$(printf '%s\n' "${TAGS}" | wc -l | tr -d ' ')
COMMIT_COUNT=$(printf '%s\n' "${COMMITS}" | wc -l | tr -d ' ')

if [ "${TAG_COUNT}" -ne 1 ]; then
    fail "в файле ${NOTICE_FILE} указано несколько разных тегов ядра:
$(printf '%s' "${TAGS}" | sed 's/^/  - /')
    Приведите NOTICE к одному значению."
fi

if [ "${COMMIT_COUNT}" -ne 1 ]; then
    fail "в файле ${NOTICE_FILE} указано несколько разных коммитов ядра:
$(printf '%s' "${TAGS}" | sed 's/^/  - /')
    Приведите NOTICE к одному значению."
fi

EXPECTED_TAG=$(printf '%s\n' "${TAGS}" | head -n 1)
EXPECTED_COMMIT=$(printf '%s\n' "${COMMITS}" | head -n 1)

# --- 4. Сравнение ----------------------------------------------------------

TAG_OK=0
COMMIT_OK=0

if [ "${EXPECTED_TAG}" = "${ACTUAL_TAG}" ]; then
    TAG_OK=1
fi

# Коммиты сравниваем без учёта регистра (в NOTICE он в нижнем регистре).
if [ "$(printf '%s' "${EXPECTED_COMMIT}" | tr 'A-Z' 'a-z')" \
     = "$(printf '%s' "${ACTUAL_COMMIT}" | tr 'A-Z' 'a-z')" ]; then
    COMMIT_OK=1
fi

if [ "${TAG_OK}" -eq 1 ] && [ "${COMMIT_OK}" -eq 1 ]; then
    printf 'OK: версия ядра согласована.\n'
    printf '  NOTICE:    тег = %s, коммит = %s\n' "${EXPECTED_TAG}" "${EXPECTED_COMMIT}"
    printf '  подмодуль: тег = %s, коммит = %s\n' "${ACTUAL_TAG}" "${ACTUAL_COMMIT}"
    if [ -n "${ACTUAL_EXACT_TAG}" ]; then
        printf '  HEAD подмодуля указывает ровно на тег upstream.\n'
    else
        printf '  ВНИМАНИЕ: HEAD подмодуля не совпадает с тегом upstream (%s).\n' "${ACTUAL_EXACT_TAG:-нет точного тега}"
    fi
    exit 0
fi

{
    printf 'ОШИБКА: версия ядра OpenVPN 3 Core в NOTICE не совпадает с подмодулем native/openvpn3.\n'
    printf '\n'
    printf '  Файл NOTICE: %s\n' "${NOTICE_FILE}"
    printf '  указано в NOTICE:    тег = %s, коммит = %s\n' "${EXPECTED_TAG}" "${EXPECTED_COMMIT}"
    printf '  фактически в подмодуле: тег = %s, коммит = %s\n' "${ACTUAL_TAG}" "${ACTUAL_COMMIT}"
    printf '\n'
    if [ "${TAG_OK}" -ne 1 ]; then
        printf '  * не совпадает тег: NOTICE «%s», подмодуль «%s»\n' "${EXPECTED_TAG}" "${ACTUAL_TAG}"
    fi
    if [ "${COMMIT_OK}" -ne 1 ]; then
        printf '  * не совпадает коммит: NOTICE «%s», подмодуль «%s»\n' "${EXPECTED_COMMIT}" "${ACTUAL_COMMIT}"
    fi
    printf '\n'
    printf 'Что сделать:\n'
    printf '  1. Зафиксировать нужную версию ядра: git submodule update --init --recursive\n'
    printf '     (или обновите указатель подмодуля на требуемый тег/коммит).\n'
    printf '  2. Привести NOTICE в соответствие: раздел 2 (таблица «Тег»/«Коммит»)\n'
    printf '     и раздел 4 (текст про зафиксированный тег).\n'
} >&2

exit 1
