#!/usr/bin/env bash
#
# Проверяет, что оформление приложения не разошлось с исходным вектором.
#
# Знак ZAE нарисован в нескольких местах: в баннере приложения, в иконке
# macOS, в иконке Android TV и в общем компоненте интерфейса. Все они
# должны быть одним и тем же контуром из `docs/branding/zae-banner.svg`,
# иначе на экране телевизора будет один знак, а в Dock — другой.
#
# Проверяется:
#   * контур знака в баннере Android TV совпадает с исходным вектором;
#   * контур знака в иконке Android TV совпадает с исходным вектором;
#   * общий компонент логотипа содержит тот же контур.
#
# Использование:
#   bash tools/check-branding.sh
#
set -euo pipefail

SCRIPT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO_ROOT=$(CDPATH='' cd -- "${SCRIPT_DIR}/.." && pwd)

BANNER="${REPO_ROOT}/docs/branding/zae-banner.svg"
ANDROID_BANNER="${REPO_ROOT}/androidApp/src/main/res/drawable/app_banner.xml"
ANDROID_ICON="${REPO_ROOT}/androidApp/src/main/res/mipmap/ic_launcher.xml"
ANDROID_ICON_FOREGROUND="${REPO_ROOT}/androidApp/src/main/res/drawable/ic_launcher_foreground.xml"
LOGO_KOTLIN="${REPO_ROOT}/shared/src/commonMain/kotlin/io/github/yokitoki/zae/shared/design/components/ZaeLogo.kt"
MANIFEST="${REPO_ROOT}/androidApp/src/main/AndroidManifest.xml"
BRANDING_XML="${REPO_ROOT}/docs/branding/zae-banner.xml"

failures=0

fail() {
    printf 'ОШИБКА: %s\n' "$*" >&2
    failures=$((failures + 1))
}

[ -f "${BANNER}" ] || { echo "ОШИБКА: не найден исходный вектор: ${BANNER}" >&2; exit 1; }

# Сравнение идёт по нормализованному виду контура: команды пути пишутся
# с запятыми в одном месте и с пробелами в другом, а в Kotlin-константе
# строка разбита на части и собрана конкатенацией.
#
# Python используется один раз: он читает исходный вектор, ищет контур
# знака и сравнивает его с найденными в файлах.
python3 - "${BANNER}" "${ANDROID_BANNER}" "${ANDROID_ICON}" \
    "${ANDROID_ICON_FOREGROUND}" "${LOGO_KOTLIN}" "${MANIFEST}" "${BRANDING_XML}" <<'PY'
import re
import sys

banner, android_banner, android_icon, android_foreground, logo_kotlin, manifest, branding_xml = sys.argv[1:8]

failures = 0


def fail(message):
    global failures
    failures += 1
    print(f"ОШИБКА: {message}", file=sys.stderr)


def normalize(text):
    """Приводит контур к единому виду: без запятых и лишних пробелов."""
    return " ".join(text.replace(",", " ").split())


banner_text = open(banner, encoding="utf-8").read()
paths = re.findall(r'<path[^>]*\sd="([^"]+)"', banner_text)
if len(paths) < 2:
    print("ОШИБКА: в исходном векторе не найдено контуров", file=sys.stderr)
    sys.exit(1)

# В исходном векторе первый путь — подложка, второй — знак.
mark = normalize(paths[1])

print("Контур знака из исходного вектора:")
print(f"  {mark[:60]}...")


def check_android(file_path, label):
    """Ищет контур знака среди контуров XML-ресурса."""
    global failures
    try:
        text = open(file_path, encoding="utf-8").read()
    except OSError as error:
        fail(f"{label}: файл не найден ({error})")
        return

    found = [normalize(p) for p in re.findall(r'android:pathData="([^"]+)"', text)]
    if mark in found:
        print(f"  ок   {label} использует контур из вектора")
    else:
        fail(f"{label} использует другой контур знака")


check_android(android_banner, "баннер Android TV")
check_android(android_icon, "ic_launcher.xml")
check_android(android_foreground, "ic_launcher_foreground.xml")

# Эталонный XML-вектор в документации: он тоже должен держать тот же
# контур, иначе он перестанет быть эталоном.
try:
    reference_text = open(branding_xml, encoding="utf-8").read()
except OSError as error:
    fail(f"эталонный вектор не найден ({error})")
else:
    reference_paths = [
        normalize(p)
        for p in re.findall(r'(?:android:)?pathData="([^"]+)"', reference_text)
    ]
    if mark in reference_paths:
        print("  ок   эталонный вектор в документации использует контур из вектора")
    else:
        fail("эталонный вектор в документации использует другой контур знака")

# Общий компонент логотипа: контур разбит на строки и собирается
# конкатенацией, поэтому строки склеиваются перед сравнением.
try:
    kotlin_text = open(logo_kotlin, encoding="utf-8").read()
except OSError as error:
    fail(f"общий компонент логотипа: файл не найден ({error})")
    kotlin_text = ""

if kotlin_text:
    block = re.search(
        r'MARK_COMMANDS:\s*String\s*=\s*(.*?)\n\n',
        kotlin_text,
        re.DOTALL,
    )
    if not block:
        fail("в общем компоненте логотипа не найдена константа MARK_COMMANDS")
    else:
        # Из блока вынимаются только строки контура: имя свойства и
        # служебные слова отбрасываются.
        pieces = re.findall(r'"([^"]*)"', block.group(1))
        assembled = normalize("".join(pieces))
        if assembled == mark:
            print("  ок   общий компонент логотипа использует контур из вектора")
        else:
            fail("общий компонент логотипа использует другой контур знака")

# Цвета оформления: подложка и акцент знака. В векторе они заданы явно,
# в Android-ресурсах — теми же значениями, в общем компоненте — числами.
BACKGROUND = "111318"
ACCENT = "AFC6FF"

# Передний слой адаптивной иконки содержит только знак: подложка задана
# отдельным ресурсом цвета.
for file_path, label, required in (
    (android_banner, "баннер Android TV", {BACKGROUND, ACCENT}),
    (android_icon, "ic_launcher.xml", {BACKGROUND, ACCENT}),
    (android_foreground, "ic_launcher_foreground.xml", {ACCENT}),
    (branding_xml, "эталонный вектор в документации", {BACKGROUND, ACCENT}),
):
    try:
        text = open(file_path, encoding="utf-8").read()
    except OSError:
        continue
    colors = {c.upper() for c in re.findall(r'#([0-9A-Fa-f]{6})', text)}
    if required <= colors:
        print(f"  ок   {label} использует фирменные цвета")
    else:
        fail(f"{label} использует другие цвета: {sorted(colors)}")

if failures:
    print(f"\nОформление разошлось с исходным вектором: {failures} расхождений.", file=sys.stderr)
    sys.exit(1)

# Манифест должен ссылаться на адаптивную иконку: она лежит в `mipmap`,
# и ссылка на `drawable` привела бы к тому, что лаунчер покажет обычный
# вектор вместо иконки, умеющей менять форму под маску.
try:
    manifest_text = open(manifest, encoding="utf-8").read()
except OSError as error:
    print(f"ОШИБКА: манифест не найден ({error})", file=sys.stderr)
    sys.exit(1)

if 'android:icon="@mipmap/ic_launcher"' in manifest_text:
    print("  ок   манифест ссылается на адаптивную иконку")
else:
    print(
        "ОШИБКА: манифест не ссылается на @mipmap/ic_launcher — "
        "адаптивная иконка не будет использована",
        file=sys.stderr,
    )
    sys.exit(1)

print("\nОформление совпадает с исходным вектором.")
PY

