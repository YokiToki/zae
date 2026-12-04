#!/usr/bin/env bash
#
# Проверка самодостаточности патчей ZAE к ядру OpenVPN 3 Core.
#
# Патчи лежат в native/patches/openvpn3 и накладываются на подмодуль
# native/openvpn3. Скрипт проверяет, что:
#
#   * каждый патч применяется к чистому upstream-тегу без конфликтов;
#   * результат применения всех патчей совпадает с рабочим деревом
#     подмодуля — то есть патчи описывают ровно те изменения, которые
#     попадают в собираемый бинарник.
#
# Второе условие важно для лицензионной чистоты: опубликованный архив
# исходников долженallow получателю собрать то же ядро, что и у нас.
#
# Скрипт падает с кодом 1, если хотя бы одно условие нарушено.
#
# Использование:
#   bash tools/check-core-patches.sh
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)
SUBMODULE_DIR="${REPO_ROOT}/native/openvpn3"
PATCH_DIR="${REPO_ROOT}/native/patches/openvpn3"

fail() {
    printf 'ОШИБКА: %s\n' "$*" >&2
    exit 1
}

info() {
    printf '  %s\n' "$*"
}

if [ ! -e "${SUBMODULE_DIR}/.git" ]; then
    fail "подмодуль native/openvpn3 не инициализирован"
fi

if [ ! -d "${PATCH_DIR}" ]; then
    fail "каталог патчей не найден: ${PATCH_DIR}"
fi

shopt -s nullglob
PATCHES=("${PATCH_DIR}"/*.patch)
shopt -u nullglob

if [ ${#PATCHES[@]} -eq 0 ]; then
    fail "в ${PATCH_DIR} нет ни одного патча"
fi

# Тег upstream, от которого отталкиваются патчи.
BASE_TAG=$(git -C "${SUBMODULE_DIR}" describe --tags --abbrev=0 HEAD 2>/dev/null || true)
if [ -z "${BASE_TAG}" ]; then
    fail "не удалось определить тег подмодуля (нужны теги: git -C native/openvpn3 fetch --tags)"
fi

info "upstream-тег: ${BASE_TAG}"
info "патчей: ${#PATCHES[@]}"

WORK_DIR=$(mktemp -d)
cleanup() {
    rm -rf "${WORK_DIR}"
}
trap cleanup EXIT

# Чистая копия upstream-тега: без наложенных патчей и без изменений
# рабочего дерева подмодуля.
CLEAN_DIR="${WORK_DIR}/clean"
git clone --quiet --no-checkout "${SUBMODULE_DIR}" "${CLEAN_DIR}"
git -C "${CLEAN_DIR}" checkout --quiet "${BASE_TAG}"

# Патчи применяются по именам: порядок в каталоге задаёт порядок наложения.
for patch in "${PATCHES[@]}"; do
    name=$(basename "${patch}")
    if ! git -C "${CLEAN_DIR}" apply --check "${patch}" 2>/dev/null; then
        printf '  не применяется к %s: %s\n' "${BASE_TAG}" "${name}" >&2
        git -C "${CLEAN_DIR}" apply --check "${patch}" 2>&1 | head -5 >&2 || true
        fail "патч ${name} не применим к чистому upstream"
    fi
    git -C "${CLEAN_DIR}" apply "${patch}"
    info "применён: ${name}"
done

# Патчи накладываются на рабочее дерево подмодуля при конфигурации CMake
# (native/cmake/apply_openvpn3_patches.cmake). Здесь нужно получить то же
# состояние: в чистой выкатке подмодуля патчей ещё нет, и сравнивать с
# ней нечего. Применение идемпотентно — уже наложенный патч пропускается,
# поэтому скрипт не мешает ни сборке, ни повторному запуску.
for patch in "${PATCHES[@]}"; do
    name=$(basename "${patch}")
    if git -C "${SUBMODULE_DIR}" apply --reverse --check "${patch}" 2>/dev/null; then
        info "уже применён: ${name}"
        continue
    fi
    if ! git -C "${SUBMODULE_DIR}" apply --check "${patch}" 2>/dev/null; then
        fail "патч ${name} не применим к рабочему дереву подмодуля"
    fi
    git -C "${SUBMODULE_DIR}" apply "${patch}"
    info "наложен на подмодуль: ${name}"
done

# Патченная копия и рабочее дерево подмодуля должны совпадать.
PATCHED_STAT=$(git -C "${CLEAN_DIR}" diff --stat | tail -1)
LOCAL_STAT=$(git -C "${SUBMODULE_DIR}" diff --stat | tail -1)

if [ "${PATCHED_STAT}" != "${LOCAL_STAT}" ]; then
    printf '  патченная копия: %s\n' "${PATCHED_STAT}" >&2
    printf '  рабочее дерево: %s\n' "${LOCAL_STAT}" >&2
    fail "патчи не описывают все изменения рабочего дерева подмодуля"
fi

# Сравниваем не только сводку, но и сам diff: сводка может совпасть при
# разном содержимом.
git -C "${CLEAN_DIR}" diff > "${WORK_DIR}/patched.diff"
git -C "${SUBMODULE_DIR}" diff > "${WORK_DIR}/local.diff"

if ! diff -u "${WORK_DIR}/patched.diff" "${WORK_DIR}/local.diff" > "${WORK_DIR}/diff.diff"; then
    head -40 "${WORK_DIR}/diff.diff" >&2
    fail "патченная копия отличается от рабочего дерева подмодуля"
fi

info "патченная копия совпадает с рабочим деревом подмодуля"
info "${PATCHED_STAT}"
