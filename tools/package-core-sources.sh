#!/usr/bin/env bash
#
# Сборка архива исходников ядра OpenVPN 3 Core для релизных артефактов ZAE.
#
# Что делает скрипт:
#   1. Проверяет, что подмодуль native/openvpn3 инициализирован.
#   2. Определяет фактическую версию ядра (тег и коммит) в подмодуле.
#   3. Выгружает исходники ядра через `git archive` (без мусора рабочего
#      дерева: в архив попадает ровно состояние указанного коммита).
#   4. Добавляет внутрь архива файл со списком изменений относительно
#      upstream-тега (git diff --stat и git log).
#   5. Упаковывает всё в dist/openvpn3-<версия>.tar.gz и печатает путь
#      к архиву и его SHA-256.
#
# Требования MPL-2.0: получатель бинарного релиза должен иметь доступ к
# исходникам ядра; этот архив — один из способов такого доступа
# (см. NOTICE, раздел 4, и docs/packaging.md, раздел 5).
#
# Использование:
#   bash tools/package-core-sources.sh
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)
SUBMODULE_DIR="${REPO_ROOT}/native/openvpn3"
DIST_DIR="${REPO_ROOT}/dist"

fail() {
    printf 'ОШИБКА: %s\n' "$*" >&2
    exit 1
}

info() {
    printf '%s\n' "$*"
}

# --- 1. Проверка подмодуля -------------------------------------------------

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

# --- 2. Определение версии ядра -------------------------------------------

# Теги подмодуля нужны для определения версии и базы для сравнения изменений.
# При неглубоком клонировании (например, в CI) теги могут отсутствовать —
# в этом случае пытаемся их получить.
fetch_submodule_tags() {
    git -C "${SUBMODULE_DIR}" fetch --tags --force --quiet origin >/dev/null 2>&1 \
        || git -C "${SUBMODULE_DIR}" fetch --tags --force --quiet --unshallow origin >/dev/null 2>&1 \
        || true
}

CORE_COMMIT=$(git -C "${SUBMODULE_DIR}" rev-parse HEAD)
CORE_EXACT_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --exact-match "${CORE_COMMIT}" 2>/dev/null || true)
CORE_BASE_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --abbrev=0 "${CORE_COMMIT}" 2>/dev/null || true)

if [ -z "${CORE_BASE_TAG}" ] || [ -z "${CORE_EXACT_TAG}" ]; then
    fetch_submodule_tags
    CORE_EXACT_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --exact-match "${CORE_COMMIT}" 2>/dev/null || true)
    CORE_BASE_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --abbrev=0 "${CORE_COMMIT}" 2>/dev/null || true)
fi

if [ -z "${CORE_BASE_TAG}" ]; then
    fail "в подмодуле native/openvpn3 не найдено ни одного тега, невозможно
    определить версию ядра и базу для сравнения изменений.
    Получите теги командой:
        git -C native/openvpn3 fetch --tags --force origin"
fi

if [ -n "${CORE_EXACT_TAG}" ]; then
    CORE_TAG="${CORE_EXACT_TAG}"
else
    # HEAD не совпадает с тегом: в названии архива добавляем короткий коммит,
    # чтобы версия однозначно идентифицировала состояние исходников.
    CORE_TAG="${CORE_BASE_TAG}-$(printf '%s' "${CORE_COMMIT}" | cut -c1-8)"
fi

# Тег upstream содержит «/» (release/3.11.8) — в имени файла и префиксе
# каталога заменяем его на «-» (openvpn3-release-3.11.8).
CORE_SLUG=$(printf '%s' "${CORE_TAG}" | tr '/' '-')
PREFIX="openvpn3-${CORE_SLUG}"

info "Версия ядра:    ${CORE_TAG}"
info "Коммит ядра:    ${CORE_COMMIT}"
info "База для diff:  ${CORE_BASE_TAG}"

# --- 3. Выгрузка исходников через git archive ------------------------------

TMP_DIR=$(mktemp -d)
cleanup() {
    rm -rf "${TMP_DIR}"
}
trap cleanup EXIT

git -C "${SUBMODULE_DIR}" archive --format=tar --prefix="${PREFIX}/" "${CORE_COMMIT}" \
    | tar -x -C "${TMP_DIR}"

# --- 4. Патчи ZAE и изменения относительно upstream-тега -------------------

# Подмодуль остаётся в состоянии upstream: правки ZAE хранятся отдельными
# патчами в native/patches/openvpn3 и накладываются на рабочее дерево при
# конфигурации CMake. Именно эти патчи — модификации Covered Software, и по
# MPL-2.0 они должны быть опубликованы вместе с бинарной формой ядра.
#
# Поэтому в архив кладутся обе формы: сами патчи (каноническая) и diff
# рабочего дерева (проверка, что применённый набор совпадает с тем, что
# попало в бинарник).
mkdir -p "${TMP_DIR}/${PREFIX}/patches"
PATCH_COUNT=0
if [ -d "${REPO_ROOT}/native/patches/openvpn3" ]; then
    for patch in "${REPO_ROOT}"/native/patches/openvpn3/*.patch; do
        [ -e "${patch}" ] || continue
        cp "${patch}" "${TMP_DIR}/${PREFIX}/patches/"
        PATCH_COUNT=$((PATCH_COUNT + 1))
    done
fi
if [ "${PATCH_COUNT}" -gt 0 ]; then
    info ""
    info "В архив включены патчи ZAE к ядру: ${PATCH_COUNT}"
fi

DIRTY_PATCH=""
if [ -n "$(git -C "${SUBMODULE_DIR}" status --porcelain)" ]; then
    info ""
    info "Рабочее дерево подмодуля содержит незакоммиченные изменения"
    info "  (наложенные патчи ZAE). Они попадают в собираемый бинарник,"
    info "  поэтому diff сохраняется в архиве отдельным файлом."
    DIRTY_PATCH="patches/zae-local-changes.patch"
    git -C "${SUBMODULE_DIR}" diff > "${TMP_DIR}/${PREFIX}/${DIRTY_PATCH}"
fi

CHANGES_FILE="${TMP_DIR}/${PREFIX}/CHANGES-ZAE.md"
{
    printf '# Изменения OpenVPN 3 Core относительно upstream\n\n'
    printf 'Ядро OpenVPN 3 Core включено в ZAE как git-подмодуль `native/openvpn3`.\n'
    printf 'Архив собран из состояния коммита `%s`.\n\n' "${CORE_COMMIT}"
    printf '* Репозиторий: https://github.com/OpenVPN/openvpn3\n'
    printf '* Upstream-тег: `%s`\n' "${CORE_BASE_TAG}"
    printf '* Коммит: `%s`\n' "${CORE_COMMIT}"
    printf '* Лицензия: MPL-2.0 OR AGPL-3.0-only WITH openvpn3-openssl-exception\n'
    printf '  (проект ZAE распространяет ядро под MPL-2.0).\n\n'

    printf '## Список коммитов относительно upstream-тега (`%s..%s`)\n\n' \
        "${CORE_BASE_TAG}" "${CORE_COMMIT}"
    printf '```\n'
    git -C "${SUBMODULE_DIR}" log --oneline "${CORE_BASE_TAG}..${CORE_COMMIT}" || true
    printf '```\n\n'

    printf '## Статистика изменений (`git diff --stat %s..%s`)\n\n' \
        "${CORE_BASE_TAG}" "${CORE_COMMIT}"
    printf '```\n'
    git -C "${SUBMODULE_DIR}" diff --stat "${CORE_BASE_TAG}..${CORE_COMMIT}" || true
    printf '```\n\n'

    printf 'Модификации ядра публикуются в исходном виде под лицензией MPL-2.0,\n'
    printf 'как того требует MPL-2.0 §3.3 (см. NOTICE проекта, раздел 2).\n\n'

    printf '## Патчи ZAE к ядру\n\n'
    printf 'Подмодуль `native/openvpn3` остаётся в состоянии upstream: правки ZAE\n'
    printf 'хранятся отдельными патчами и накладываются на рабочее дерево при\n'
    printf 'конфигурации CMake (`native/cmake/apply_openvpn3_patches.cmake`).\n'
    printf 'В этом архиве патчи лежат в каталоге `patches/`.\n\n'
    if [ "${PATCH_COUNT}" -gt 0 ]; then
        printf '```\n'
        for patch in "${TMP_DIR}/${PREFIX}"/patches/*.patch; do
            [ -e "${patch}" ] || continue
            base=$(basename "${patch}")
            case "${base}" in
                zae-local-changes.patch) continue ;;
            esac
            printf '%s:\n' "${base}"
            git -C "${SUBMODULE_DIR}" apply --stat "${patch}" 2>/dev/null || true
            printf '\n'
        done
        printf '```\n\n'
    fi
} > "${CHANGES_FILE}"

if [ -n "${DIRTY_PATCH}" ]; then
    {
        printf '\n## Применённые к рабочему дереву изменения\n\n'
        printf 'Рабочее дерево подмодуля содержит незакоммиченные изменения: это\n'
        printf 'наложенные патчи ZAE из каталога `patches/`. Полный diff сохранён в\n'
        printf 'файле `%s` и может быть применён к распакованным исходникам командой\n' "${DIRTY_PATCH}"
        printf '`git apply %s`.\n\n' "${DIRTY_PATCH}"
        printf '```\n'
        git -C "${SUBMODULE_DIR}" diff --stat || true
        printf '```\n'
    } >> "${CHANGES_FILE}"
fi

# Метаданные источника: позволяют получателю идентифицировать версию ядра.
INFO_FILE="${TMP_DIR}/${PREFIX}/OPENVPN3-SOURCE-INFO.txt"
{
    printf 'OpenVPN 3 Core — исходники, включённые в релиз ZAE\n'
    printf '====================================================\n\n'
    printf 'project      = OpenVPN 3 Core\n'
    printf 'repository   = https://github.com/OpenVPN/openvpn3\n'
    printf 'tag          = %s\n' "${CORE_TAG}"
    printf 'upstream_tag = %s\n' "${CORE_BASE_TAG}"
    printf 'commit       = %s\n' "${CORE_COMMIT}"
    printf 'license      = MPL-2.0 OR AGPL-3.0-only WITH openvpn3-openssl-exception\n'
    printf 'selected     = MPL-2.0\n'
    printf '\nПолный текст лицензии MPL-2.0: LICENSES/MPL-2.0.txt\n'
    printf 'Исключение OpenSSL: LICENSES/openvpn3-openssl-exception.txt\n'
} > "${INFO_FILE}"

# --- 5. Упаковка и проверка состава архива --------------------------------

mkdir -p "${DIST_DIR}"
ARCHIVE_PATH="${DIST_DIR}/${PREFIX}.tar.gz"

tar -czf "${ARCHIVE_PATH}" -C "${TMP_DIR}" "${PREFIX}"

# Обязательная проверка: в архиве должны быть исходники ядра, а в них —
# корневой CMakeLists.txt ядра (иначе получатель не сможет собрать ядро).
if ! tar -tzf "${ARCHIVE_PATH}" | grep -qx "${PREFIX}/CMakeLists.txt"; then
    fail "в архиве ${ARCHIVE_PATH} отсутствует ${PREFIX}/CMakeLists.txt —
    исходники ядра собраны неполно."
fi

if ! tar -tzf "${ARCHIVE_PATH}" | grep -qx "${PREFIX}/CHANGES-ZAE.md"; then
    fail "в архиве ${ARCHIVE_PATH} отсутствует файл со списком изменений."
fi

# --- 6. Контрольная сумма --------------------------------------------------

if command -v sha256sum >/dev/null 2>&1; then
    SHA256=$(sha256sum "${ARCHIVE_PATH}" | awk '{print $1}')
elif command -v shasum >/dev/null 2>&1; then
    SHA256=$(shasum -a 256 "${ARCHIVE_PATH}" | awk '{print $1}')
else
    SHA256=$(openssl dgst -sha256 "${ARCHIVE_PATH}" | awk '{print $NF}')
fi

info ""
info "Архив исходников ядра создан:"
info "  путь:    ${ARCHIVE_PATH}"
info "  размер:  $(wc -c < "${ARCHIVE_PATH}" | tr -d ' ') байт"
info "  sha256:  ${SHA256}"
info ""
info "Проверка целостности (macOS):  shasum -a 256 -c ${PREFIX}.tar.gz.sha256"
info "Проверка целостности (Linux):  sha256sum -c ${PREFIX}.tar.gz.sha256"

# Рядом с архивом кладём файл с суммой — так его можно проверить одной командой.
printf '%s  %s\n' "${SHA256}" "$(basename "${ARCHIVE_PATH}")" \
    > "${ARCHIVE_PATH}.sha256"
