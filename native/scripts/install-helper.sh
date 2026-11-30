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
#   sudo native/scripts/install-helper.sh              # сборка и установка
#   sudo native/scripts/install-helper.sh --no-build   # только установка
#   sudo native/scripts/install-helper.sh --uninstall  # удаление
#   sudo native/scripts/install-helper.sh --status     # состояние

set -euo pipefail

readonly LABEL="io.github.yokitoki.zae"
readonly HELPER_PATH="/Library/PrivilegedHelperTools/zae-helper"
readonly PLIST_PATH="/Library/LaunchDaemons/${LABEL}.plist"
readonly RUNTIME_DIR="/var/run/zae"
readonly SOCKET_PATH="${RUNTIME_DIR}/helper.sock"
readonly LOG_PATH="/var/log/zae-helper.log"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
readonly SCRIPT_DIR
readonly NATIVE_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
readonly SOURCE_DIR="$(cd "${NATIVE_DIR}/.." && pwd)"

DO_BUILD=1
ACTION="install"

log() {
    printf '[zae] %s\n' "$*"
}

die() {
    printf '[zae] ОШИБКА: %s\n' "$*" >&2
    exit 1
}

require_root() {
    if [[ "${EUID}" -ne 0 ]]; then
        die "Требуются права root. Запустите через sudo."
    fi
}

require_macos() {
    if [[ "$(uname -s)" != "Darwin" ]]; then
        die "Скрипт предназначен только для macOS."
    fi
}

build_helper() {
    log "Сборка привилегированного помощника..."
    if ! command -v cmake >/dev/null 2>&1; then
        die "Не найден cmake. Установите его: brew install cmake ninja"
    fi

    cmake --preset macos-arm64 --source "${NATIVE_DIR}" \
          --build "${NATIVE_DIR}/build/macos-arm64" >/dev/null 2>&1 ||
        cmake --preset macos-arm64 --source "${NATIVE_DIR}"

    cmake --build "${NATIVE_DIR}/build/macos-arm64" --preset macos-arm64

    local built="${NATIVE_DIR}/build/macos-arm64/helper/zae-helper"
    [[ -f "${built}" ]] || die "Сборка не создала ${built}"
    log "Собрано: ${built}"
}

install_helper() {
    local built="${NATIVE_DIR}/build/macos-arm64/helper/zae-helper"

    if [[ ! -f "${built}" ]]; then
        die "Не найден собранный помощник: ${built}. Запустите скрипт без --no-build."
    fi

    log "Остановка ранее установленного помощника..."
    uninstall_helper 2>/dev/null || true

    log "Установка бинарника в ${HELPER_PATH}..."
    install -o root -g wheel -m 0755 "${built}" "${HELPER_PATH}"

    log "Установка launchd-описания в ${PLIST_PATH}..."
    install -o root -g wheel -m 0644 \
        "${NATIVE_DIR}/helper/${LABEL}.plist" "${PLIST_PATH}"

    log "Создание каталога ${RUNTIME_DIR}..."
    install -d -o root -g wheel -m 0755 "${RUNTIME_DIR}"

    log "Создание файла журнала ${LOG_PATH}..."
    touch "${LOG_PATH}"
    chown root:wheel "${LOG_PATH}"
    chmod 0640 "${LOG_PATH}"

    log "Загрузка демона в launchd..."
    launchctl bootstrap system "${PLIST_PATH}" ||
        launchctl load -w "${PLIST_PATH}"

    log "Готово. Состояние:"
    launchctl print "system/${LABEL}" 2>/dev/null | sed 's/^/[zae]   /' || true
}

uninstall_helper() {
    log "Выгрузка демона из launchd..."
    launchctl bootout "system/${LABEL}" 2>/dev/null || true

    log "Удаление launchd-описания..."
    rm -f "${PLIST_PATH}"

    log "Удаление бинарника..."
    rm -f "${HELPER_PATH}"

    log "Удаление каталога ${RUNTIME_DIR}..."
    rm -rf "${RUNTIME_DIR}"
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
        printf '[zae]   сокет:         %s\n' "${SOCKET_PATH}"
    else
        printf '[zae]   сокет:         отсутствует\n'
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
            -h|--help)
                sed -n '2,20p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'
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
            log "Помощник удалён."
            ;;
        install)
            require_root
            if [[ "${DO_BUILD}" -eq 1 ]]; then
                build_helper
            fi
            install_helper
            ;;
    esac
}

main "$@"
