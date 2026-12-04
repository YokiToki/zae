#!/usr/bin/env bash
#
# Установка и удаление привилегированного помощника ZAE (macOS).
#
# Помощник устанавливается как LaunchDaemon:
#   /Library/PrivilegedHelperTools/zae-helper
#   /Library/LaunchDaemons/io.github.yokitoki.zae.plist
#
# Требования: macOS 13+, Apple Silicon, права root, наличие launchctl.
#
# Использование:
#   sudo native/scripts/install-helper.sh                    # сборка и установка
#   sudo native/scripts/install-helper.sh --no-build         # только установка
#   sudo native/scripts/install-helper.sh --user alice       # разрешить другого пользователя
#   sudo native/scripts/install-helper.sh --uninstall        # удаление
#   sudo native/scripts/install-helper.sh --status           # состояние
#   native/scripts/install-helper.sh --dry-run               # показать действия (без root)
#   sudo ./install-helper.sh --helper ./zae-helper           # свой бинарник
#
# Скрипт работает и вне дерева репозитория: в этом случае бинарник
# помощника и шаблон launchd-описания должны лежать рядом со скриптом
# (файлы `zae-helper` и `io.github.yokitoki.zae.plist`), а путь к
# бинарнику указывается явно:
#   sudo ./install-helper.sh --helper ./zae-helper
#
# Установка фиксирует идентификатор пользователя, которому разрешено
# работать с помощником. Помощник работает от root, поэтому проверка
# подключившегося процесса обязательна: без неё любой локальный пользователь
# получил бы возможность менять маршруты и DNS системы.

set -euo pipefail

readonly LABEL="io.github.yokitoki.zae"
readonly HELPER_PATH="/Library/PrivilegedHelperTools/zae-helper"
readonly PLIST_PATH="/Library/LaunchDaemons/${LABEL}.plist"
readonly RUNTIME_DIR="/var/run/zae"
readonly SOCKET_PATH="${RUNTIME_DIR}/helper.sock"
readonly UID_PATH="${RUNTIME_DIR}/allowed-uid"
readonly LOG_PATH="/var/log/zae-helper.log"
readonly PF_CONF="/etc/pf.conf"
readonly PF_ANCHOR_LINE='anchor "zae"'

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly SCRIPT_DIR
readonly NATIVE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
readonly SOURCE_DIR="$(cd "${NATIVE_DIR}/.." && pwd)"

DO_BUILD=1
ACTION="install"
DRY_RUN=0
ALLOWED_USER=""
ASSUME_YES=0
HELPER_BIN=""
HELPER_SOURCE=""
TEMPLATE_PATH=""
TARGET_USER=""

log() {
    printf '[zae] %s\n' "$*"
}

die() {
    printf '[zae] ОШИБКА: %s\n' "$*" >&2
    exit 1
}

# Находит шаблон launchd-описания и записывает путь в TEMPLATE_PATH.
#
# В дереве репозитория шаблон лежит в native/helper, а при установке из
# релиза — рядом со скриптом. Оба случая поддержаны, потому что релиз
# раздаётся отдельными файлами, а не копией репозитория.
#
# Результат возвращается кодом, а не через stdout: вызов внутри подстановки
# команды выполнялся бы в подпроцессе, где die() прервал бы только его, и
# вызывающий код получил бы пустой путь вместо отказа.
resolve_template() {
    local candidates=(
        "${SCRIPT_DIR}/../helper/${LABEL}.plist"
        "${SCRIPT_DIR}/${LABEL}.plist"
    )
    local candidate
    for candidate in "${candidates[@]}"; do
        if [[ -f "${candidate}" ]]; then
            TEMPLATE_PATH="${candidate}"
            return 0
        fi
    done
    return 1
}

# Находит бинарник помощника и записывает путь в HELPER_SOURCE.
#
# Порядок поиска: путь, заданный явно (--helper), результат сборки в дереве
# репозитория, файл рядом со скриптом — так релиз устанавливается прямо из
# файлов, скачанных с GitHub Releases.
resolve_helper_bin() {
    if [[ -n "${HELPER_BIN}" ]]; then
        if [[ ! -f "${HELPER_BIN}" ]]; then
            printf '[zae] ОШИБКА: Файл помощника не найден: %s\n' "${HELPER_BIN}" >&2
            return 1
        fi
        HELPER_SOURCE="${HELPER_BIN}"
        return 0
    fi

    local candidates=(
        "${NATIVE_DIR}/build/macos-arm64/helper/zae-helper"
        "${SCRIPT_DIR}/zae-helper"
    )
    local candidate
    for candidate in "${candidates[@]}"; do
        if [[ -f "${candidate}" ]]; then
            HELPER_SOURCE="${candidate}"
            return 0
        fi
    done

    printf '[zae] ОШИБКА: Не найден бинарник помощника. Соберите его (без --no-build) или укажите путь: --helper путь\n' >&2
    return 1
}

# Выводит команду и, если это не пробный запуск, выполняет её.
run() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   %s\n' "$*"
        return 0
    fi
    "$@"
}

require_root() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        return 0
    fi
    if [[ "${EUID}" -ne 0 ]]; then
        die "Требуются права root. Запустите через sudo."
    fi
}

require_macos() {
    if [[ "$(uname -s)" != "Darwin" ]]; then
        die "Скрипт предназначен только для macOS."
    fi
}

# Определяет пользователя, которому выдаётся разрешение.
#
# Порядок: явный --user, потом пользователь, который вызвал sudo, потом
# владелец текущего каталога. Последний вариант нужен для установки из
# сессии без sudo, где SUDO_USER пуст.
#
# Результат возвращается кодом и записывается в TARGET_USER: вызов внутри
# подстановки команды выполнялся бы в подпроцессе, где die() прервал бы
# только его, и вызывающий код получил бы пустое имя вместо отказа.
resolve_target_user() {
    local candidate="${ALLOWED_USER}"

    if [[ -z "${candidate}" && -n "${SUDO_USER:-}" && "${SUDO_USER}" != "root" ]]; then
        candidate="${SUDO_USER}"
    fi

    if [[ -z "${candidate}" ]]; then
        candidate="$(id -un)"
    fi

    if ! id "${candidate}" >/dev/null 2>&1; then
        printf '[zae] ОШИБКА: Пользователь не найден: %s\n' "${candidate}" >&2
        return 1
    fi

    TARGET_USER="${candidate}"
    return 0
}

build_helper() {
    log "Сборка привилегированного помощника..."

    # Сборка возможна только в дереве репозитория: пресет и исходники ядра
    # лежат рядом со скриптом. Установка из файлов релиза идёт с --no-build.
    if [[ ! -f "${NATIVE_DIR}/CMakePresets.json" ]]; then
        die "Сборка недоступна вне дерева репозитория. Укажите готовый бинарник: --helper путь"
    fi

    # Сборка выполняется от имени обычного пользователя. Под root артефакты
    # в каталоге сборки достались бы root'у, и последующая сборка обычным
    # пользователем падала бы с отказом в правах. Кроме того, у brew
    # свой cmake, недоступный root'у по путям.
    local runner=()
    if [[ "$(id -u)" -eq 0 && -n "${SUDO_USER:-}" ]]; then
        runner=(sudo -u "${SUDO_USER}" -H)
    fi

    local cmake_bin
    cmake_bin="$(command -v cmake || true)"
    if [[ -z "${cmake_bin}" && -x /opt/homebrew/bin/cmake ]]; then
        cmake_bin=/opt/homebrew/bin/cmake
    fi
    if [[ -z "${cmake_bin}" ]]; then
        die "Не найден cmake. Установите его: brew install cmake"
    fi

    # Пресет задаёт и исходный каталог, и каталог сборки, поэтому
    # настраивать нужно из корня native.
    ( cd "${NATIVE_DIR}" && "${runner[@]}" "${cmake_bin}" --preset macos-arm64 ) >/dev/null ||
        die "Не удалось настроить сборку"

    "${runner[@]}" "${cmake_bin}" --build "${NATIVE_DIR}/build/macos-arm64" >/dev/null ||
        die "Не удалось собрать помощника"

    local built="${NATIVE_DIR}/build/macos-arm64/helper/zae-helper"
    [[ -f "${built}" ]] || die "Сборка не создала ${built}"
    log "Собрано: ${built}"
}

# Готовит launchd-описание: подставляет идентификатор разрешённого пользователя.
render_plist() {
    local uid_value="$1"

    # Подготовка идёт во временный файл: иначе источник и назначение
    # при копировании совпали бы, и install отказался бы работать.
    local target
    target="$(mktemp "${TMPDIR:-/tmp}/zae-plist.XXXXXX")"

    sed "s/__ZAE_ALLOWED_UID__/${uid_value}/" "${TEMPLATE_PATH}" > "${target}"
    printf '%s' "${target}"
}

install_helper() {
    # Пути разрешаются до начала установки: без шаблона или бинарника
    # установка не должна делать ничего — иначе в системе останется
    # неработающее описание службы.
    resolve_helper_bin || exit 1
    resolve_template || {
        printf '[zae] ОШИБКА: Не найден шаблон launchd-описания (%s.plist)\n' "${LABEL}" >&2
        exit 1
    }
    local built="${HELPER_SOURCE}"

    local target_user
    resolve_target_user || exit 1
    target_user="${TARGET_USER}"
    local target_uid
    target_uid="$(id -u "${target_user}")"

    log "Разрешённый пользователь: ${target_user} (uid=${target_uid})"

    log "Остановка ранее установленного помощника..."
    stop_service

    log "Восстановление сетевого состояния от предыдущей установки..."
    restore_network_state

    log "Объявление якоря pf для правил защиты..."
    install_pf_anchor

    log "Установка бинарника в ${HELPER_PATH}..."
    run install -o root -g wheel -m 0755 "${built}" "${HELPER_PATH}"

    log "Создание каталога ${RUNTIME_DIR}..."
    run install -d -o root -g wheel -m 0755 "${RUNTIME_DIR}"

    log "Фиксация идентификатора пользователя в ${UID_PATH}..."
    if [[ "${DRY_RUN}" -eq 0 ]]; then
        printf '%s\n' "${target_uid}" > "${UID_PATH}"
        chown root:wheel "${UID_PATH}"
        chmod 0644 "${UID_PATH}"
    else
        printf '[zae]   %s\n' "printf '%s\\n' ${target_uid} > ${UID_PATH}"
    fi

    log "Подготовка launchd-описания..."
    local rendered
    rendered="$(render_plist "${target_uid}")"
    if [[ "${DRY_RUN}" -eq 0 ]]; then
        install -o root -g wheel -m 0644 "${rendered}" "${PLIST_PATH}"
        rm -f "${rendered}"
    else
        printf '[zae]   %s\n' "install -o root -g wheel -m 0644 ${rendered} ${PLIST_PATH}"
        rm -f "${rendered}"
    fi

    log "Создание файла журнала ${LOG_PATH}..."
    if [[ "${DRY_RUN}" -eq 0 ]]; then
        touch "${LOG_PATH}"
        chown root:wheel "${LOG_PATH}"
        chmod 0640 "${LOG_PATH}"
    fi

    log "Загрузка демона в launchd..."
    load_service

    if [[ "${DRY_RUN}" -eq 0 ]]; then
        verify_installation "${target_user}" "${target_uid}"
    fi
}

# Останавливает службу, если она загружена.
stop_service() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   launchctl bootout system/%s\n' "${LABEL}"
        return 0
    fi
    launchctl bootout "system/${LABEL}" 2>/dev/null || true
}

# Загружает службу в системный домен launchd.
load_service() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   launchctl bootstrap system %s\n' "${PLIST_PATH}"
        return 0
    fi
    if launchctl bootstrap system "${PLIST_PATH}" 2>/dev/null; then
        return 0
    fi
    # Старые версии macOS и уже загруженная служба: запасной путь.
    launchctl load -w "${PLIST_PATH}"
}

# Возвращает сетевое состояние к исходному.
#
# Помощник мог остаться с изменёнными DNS после аварийного завершения.
# Восстановление обязательно: система не должна остаться без рабочего DNS.
restore_network_state() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   %s --restore-dns\n' "${HELPER_PATH}"
        return 0
    fi
    if [[ -x "${HELPER_PATH}" ]]; then
        "${HELPER_PATH}" --restore-dns || true
    fi
}

# Снимает правила сетевой защиты (kill switch, блокировка IPv6).
#
# После удаления помощника оставшиеся правила заблокировали бы трафик
# пользователя: блокировку нужно снять до удаления бинарника.
reset_network_protection() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   %s --killswitch-reset\n' "${HELPER_PATH}"
        return 0
    fi
    if [[ -x "${HELPER_PATH}" ]]; then
        "${HELPER_PATH}" --killswitch-reset || true
    fi
}

# Объявляет якорь pf, в котором живут правила защиты.#
# Правила якоря не действуют, пока на якорь не ссылается ни одно правило
# /etc/pf.conf. Ссылка добавляется последней строкой: в pf действует
# последнее подошедшее правило, поэтому решения ZAE применяются после
# правил системы.
install_pf_anchor() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   добавить в %s строку %s\n' "${PF_CONF}" "${PF_ANCHOR_LINE}"
        return 0
    fi

    if [[ ! -f "${PF_CONF}" ]]; then
        printf '[zae]   %s не найден: правила защиты не будут действовать\n' "${PF_CONF}" >&2
        return 1
    fi

    if grep -qxF "${PF_ANCHOR_LINE}" "${PF_CONF}"; then
        return 0
    fi

    printf '\n# ZAE: сетевая защита (kill switch, блокировка IPv6).\n%s\n' "${PF_ANCHOR_LINE}" \
        >> "${PF_CONF}"
    return 0
}

# Убирает ссылку на якорь ZAE из набора правил pf.
remove_pf_anchor() {
    if [[ "${DRY_RUN}" -eq 1 ]]; then
        printf '[zae]   убрать из %s строку %s\n' "${PF_CONF}" "${PF_ANCHOR_LINE}"
        return 0
    fi

    if [[ ! -f "${PF_CONF}" ]]; then
        return 0
    fi

    local temporary
    temporary="$(mktemp "${TMPDIR:-/tmp}/zae-pfconf.XXXXXX")"
    grep -vxF "${PF_ANCHOR_LINE}" "${PF_CONF}" > "${temporary}" || true
    cat "${temporary}" > "${PF_CONF}"
    rm -f "${temporary}"
    return 0
}

# Проверяет результат установки.
verify_installation() {
    local target_user="$1"
    local target_uid="$2"

    log "Проверка прав каталога ${RUNTIME_DIR}..."
    local permissions
    permissions="$(ls -ld "${RUNTIME_DIR}")"
    printf '[zae]   %s\n' "${permissions}"
    # Группа и другие не должны иметь права на запись: иначе сокет
    # можно было бы подменить постороннему процессу.
    local mode="${permissions:0:10}"
    local group_mode="${mode:4:3}"
    local other_mode="${mode:7:3}"
    if [[ "${group_mode}" == *w* || "${other_mode}" == *w* ]]; then
        die "У каталога ${RUNTIME_DIR} есть права на запись для группы или других: ${mode}"
    fi

    log "Проверка загрузки службы..."
    if ! launchctl print "system/${LABEL}" >/dev/null 2>&1; then
        die "Служба не зарегистрирована в launchd"
    fi

    log "Ожидание сокета ${SOCKET_PATH}..."
    local waited=0
    while [[ "${waited}" -lt 15 ]]; do
        if [[ -S "${SOCKET_PATH}" ]]; then
            break
        fi
        sleep 1
        waited=$((waited + 1))
    done
    if [[ ! -S "${SOCKET_PATH}" ]]; then
        die "Помощник не создал сокет ${SOCKET_PATH}. Журнал: ${LOG_PATH}"
    fi

    log "Проверка владельца сокета..."
    local owner
    owner="$(stat -f '%Su' "${SOCKET_PATH}")"
    printf '[zae]   владелец сокета: %s (ожидался %s)\n' "${owner}" "${target_user}"
    if [[ "${owner}" != "${target_user}" ]]; then
        die "Сокет принадлежит ${owner}, а не ${target_user}"
    fi

    # Права берутся числом (%Lp): %Sp добавляет тип файла, и сравнение
    # со строкой "600" никогда не сходилось бы.
    local socket_permissions
    socket_permissions="$(stat -f '%Lp' "${SOCKET_PATH}")"
    printf '[zae]   права сокета: %s\n' "${socket_permissions}"
    if [[ "${socket_permissions}" != "600" ]]; then
        die "Неверные права на сокет: ${socket_permissions} (ожидалось 600)"
    fi

    log "Проверка ограничения по идентификатору пользователя..."
    local allowed
    allowed="$(tr -d '[:space:]' < "${UID_PATH}")"
    if [[ "${allowed}" != "${target_uid}" ]]; then
        die "В ${UID_PATH} записан ${allowed}, а ожидался ${target_uid}"
    fi

    log "Готово. Состояние:"
    launchctl print "system/${LABEL}" 2>/dev/null | sed 's/^/[zae]   /' | head -20 || true
}

uninstall_helper() {
    local target_user
    resolve_target_user || exit 1
    target_user="${TARGET_USER}"

    if [[ "${ASSUME_YES}" -eq 0 && "${DRY_RUN}" -eq 0 ]]; then
        printf '[zae] Удаление помощника вернёт маршруты и DNS к исходному состоянию.\n'
        printf '[zae] Введите имя пользователя %s для подтверждения: ' "${target_user}"
        local answer=""
        read -r answer
        if [[ "${answer}" != "${target_user}" ]]; then
            die "Подтверждение не получено: удаление отменено."
        fi
    fi

    log "Восстановление сетевого состояния..."
    restore_network_state

    log "Снятие правил сетевой защиты..."
    reset_network_protection

    log "Удаление якоря pf..."
    remove_pf_anchor

    log "Остановка службы..."
    stop_service

    log "Ожидание завершения службы..."
    local waited=0
    while [[ "${waited}" -lt 10 ]]; do
        if ! launchctl print "system/${LABEL}" >/dev/null 2>&1; then
            break
        fi
        sleep 1
        waited=$((waited + 1))
    done

    log "Удаление launchd-описания..."
    run rm -f "${PLIST_PATH}"

    log "Удаление бинарника..."
    run rm -f "${HELPER_PATH}"

    log "Удаление каталога ${RUNTIME_DIR}..."
    run rm -rf "${RUNTIME_DIR}"

    if [[ "${DRY_RUN}" -eq 0 ]]; then
        if launchctl print "system/${LABEL}" >/dev/null 2>&1; then
            die "Служба всё ещё зарегистрирована в launchd"
        fi
        if [[ -e "${SOCKET_PATH}" ]]; then
            die "Сокет ${SOCKET_PATH} всё ещё доступен"
        fi
        log "Помощник удалён, сетевое состояние восстановлено."
    fi
}

show_status() {
    printf '[zae] Статус привилегированного помощника\n'
    printf '[zae]   launchd-метка: %s\n' "${LABEL}"

    if launchctl print "system/${LABEL}" >/dev/null 2>&1; then
        printf '[zae]   состояние:     загружен\n'
    else
        printf '[zae]   состояние:     не загружен\n'
    fi

    if [[ -f "${HELPER_PATH}" ]]; then
        printf '[zae]   бинарник:      %s\n' "${HELPER_PATH}"
    else
        printf '[zae]   бинарник:      отсутствует\n'
    fi

    if [[ -S "${SOCKET_PATH}" ]]; then
        printf '[zae]   сокет:         %s (владелец %s)\n' \
            "${SOCKET_PATH}" "$(stat -f '%Su' "${SOCKET_PATH}")"
    else
        printf '[zae]   сокет:         отсутствует\n'
    fi

    if [[ -f "${UID_PATH}" ]]; then
        local uid_value
        uid_value="$(tr -d '[:space:]' < "${UID_PATH}")"
        printf '[zae]   разрешён uid:  %s (%s)\n' "${uid_value}" "$(id -un "${uid_value}" 2>/dev/null || echo неизвестен)"
    else
        printf '[zae]   разрешён uid:  не зафиксирован\n'
    fi
}

main() {
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --uninstall)
                ACTION="uninstall"
                shift
                ;;
            --no-build)
                DO_BUILD=0
                shift
                ;;
            --status)
                ACTION="status"
                shift
                ;;
            --dry-run)
                DRY_RUN=1
                shift
                ;;
            --yes)
                ASSUME_YES=1
                shift
                ;;
            --user)
                ALLOWED_USER="${2:-}"
                if [[ -z "${ALLOWED_USER}" ]]; then
                    die "После --user нужно указать имя пользователя"
                fi
                shift 2
                ;;
            --helper)
                HELPER_BIN="${2:-}"
                if [[ -z "${HELPER_BIN}" ]]; then
                    die "После --helper нужно указать путь к бинарнику помощника"
                fi
                shift 2
                ;;
            -h|--help)
                sed -n '2,29p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
                exit 0
                ;;
            *)
                die "Неизвестный аргумент: $1"
                ;;
        esac
    done

    require_macos

    case "${ACTION}" in
        status)
            show_status
            ;;
        uninstall)
            require_root
            uninstall_helper
            ;;
        install)
            require_root
            if [[ "${DO_BUILD}" -eq 1 && "${DRY_RUN}" -eq 0 ]]; then
                build_helper
            fi
            install_helper
            ;;
    esac
}

main "$@"
