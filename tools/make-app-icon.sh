#!/usr/bin/env bash
#
# Собирает иконку приложения macOS (`.icns`) из исходного вектора.
#
# Источник истины — `docs/branding/zae-banner.svg`: из него берётся контур
# знака. Знак вписывается в квадратную подложку фирменного цвета, подложка
# имеет скругление в духе macOS. Готовый файл `zae.icns` лежит в репозитории,
# чтобы сборка не зависела от наличия средств рисования на машине; этот
# скрипт нужен, чтобы пересобрать иконку после правки вектора.
#
# Требования: `rsvg-convert` (рендеринг SVG) и `iconutil` (сборка `.icns`,
# входит в состав macOS).
#
# Использование:
#   bash tools/make-app-icon.sh
#
# Результат:
#   desktopApp/icons/zae.icns
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)

BANNER="${REPO_ROOT}/docs/branding/zae-banner.svg"
ICON_SVG="${REPO_ROOT}/docs/branding/zae-icon.svg"
OUTPUT="${REPO_ROOT}/desktopApp/icons/zae.icns"

command -v rsvg-convert >/dev/null 2>&1 || {
    echo "ОШИБКА: не найден rsvg-convert (macOS: brew install librsvg)" >&2
    exit 1
}
command -v iconutil >/dev/null 2>&1 || {
    echo "ОШИБКА: не найден iconutil (доступен только в macOS)" >&2
    exit 1
}
[ -f "${BANNER}" ] || { echo "ОШИБКА: не найден исходный вектор: ${BANNER}" >&2; exit 1; }

WORK_DIR=$(mktemp -d "${TMPDIR:-/tmp}/zae-app-icon.XXXXXX")
trap 'rm -rf "${WORK_DIR}"' EXIT

# Иконка рисуется квадратом 1024×1024: это размер, который macOS
# ожидает в наборе иконок.
CANVAS=1024

# Промежуточный вектор собирается из контура знака, взятого из исходного
# файла: иконка не может разойтись с баннером.
python3 - "${BANNER}" "${ICON_SVG}" "${CANVAS}" <<'PY'
import re
import sys

banner_path, icon_path, canvas = sys.argv[1], sys.argv[2], int(sys.argv[3])

text = open(banner_path, encoding="utf-8").read()

paths = re.findall(r'<path[^>]*\sd="([^"]+)"', text)
if len(paths) < 2:
    sys.exit("ОШИБКА: в исходном векторе не найдено контуров")

# В исходном векторе первый путь — подложка, второй — знак.
mark = paths[1]

# Границы знака в координатах исходного вектора 320×180.
mark_left, mark_top = 51.227, 58.0
mark_width, mark_height = 69.546, 64.0

# Знак занимает 45% высоты иконки: этого достаточно, чтобы он читался в
# Dock, и достаточно мало, чтобы подложка оставалась опознаваемой.
scale = (canvas * 0.45) / mark_height
offset_x = (canvas - mark_width * scale) / 2
offset_y = (canvas - mark_height * scale) / 2

# Подложка со скруглением в духе macOS.
corner = canvas * 0.2237


def rounded_rect(x, y, width, height, radius):
    """Прямоугольник со скруглёнными углами как один контур."""
    return (
        f"M{x + radius},{y}"
        f"H{x + width - radius}"
        f"A{radius},{radius} 0 0 1 {x + width},{y + radius}"
        f"V{y + height - radius}"
        f"A{radius},{radius} 0 0 1 {x + width - radius},{y + height}"
        f"H{x + radius}"
        f"A{radius},{radius} 0 0 1 {x},{y + height - radius}"
        f"V{y + radius}"
        f"A{radius},{radius} 0 0 1 {x + radius},{y}Z"
    )


svg = f"""<svg xmlns="http://www.w3.org/2000/svg" width="{canvas}" height="{canvas}" viewBox="0 0 {canvas} {canvas}">
  <path fill="#111318" d="{rounded_rect(0, 0, canvas, canvas, corner)}"/>
  <g transform="translate({offset_x} {offset_y}) scale({scale}) translate({-mark_left} {-mark_top})">
    <path fill="#AFC6FF" d="{mark}"/>
  </g>
</svg>
"""

with open(icon_path, "w", encoding="utf-8") as handle:
    handle.write(svg)
PY

echo "Промежуточный вектор: ${ICON_SVG}"

ICONSET="${WORK_DIR}/ZAE.iconset"
mkdir -p "${ICONSET}"

# Набор иконок macOS: обычный и удвоенный размер для каждого измерения.
for size in 16 32 128 256 512; do
    rsvg-convert -w "${size}" -h "${size}" "${ICON_SVG}" -o "${ICONSET}/icon_${size}x${size}.png"
done
rsvg-convert -w 32 -h 32 "${ICON_SVG}" -o "${ICONSET}/icon_16x16@2x.png"
rsvg-convert -w 64 -h 64 "${ICON_SVG}" -o "${ICONSET}/icon_32x32@2x.png"
rsvg-convert -w 256 -h 256 "${ICON_SVG}" -o "${ICONSET}/icon_128x128@2x.png"
rsvg-convert -w 512 -h 512 "${ICON_SVG}" -o "${ICONSET}/icon_256x256@2x.png"
rsvg-convert -w 1024 -h 1024 "${ICON_SVG}" -o "${ICONSET}/icon_512x512@2x.png"

mkdir -p "$(dirname -- "${OUTPUT}")"
iconutil -c icns "${ICONSET}" -o "${OUTPUT}"

printf 'Иконка собрана: %s (%s байт)\n' "${OUTPUT}" "$(wc -c < "${OUTPUT}" | tr -d ' ')"
