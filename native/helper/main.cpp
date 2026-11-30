// Привилегированный помощник ZAE для macOS.
//
// В M0 — минимальная заготовка: разбор аргументов и вывод справки.
// Полноценный LaunchDaemon, IPC-сервер и управление маршрутами/DNS — M2.

#include <chrono>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <string>
#include <thread>

#include "zae/core/config_validator.hpp"

namespace {

void printUsage() {
    std::cout << "zae-helper — привилегированный помощник ZAE (macOS)\n"
              << "\n"
              << "Использование:\n"
              << "  zae-helper --version\n"
              << "  zae-helper --daemon\n"
              << "  zae-helper --check-config <файл.ovpn>\n"
              << "  zae-helper --allowed-directives\n";
}

} // namespace

int main(int argc, char** argv) {
    if (argc < 2) {
        printUsage();
        return 1;
    }

    const std::string command = argv[1];

    if (command == "--version") {
        std::cout << "zae-helper 0.1.0\n";
        return 0;
    }

    if (command == "--daemon") {
        // Режим LaunchDaemon. Полноценный IPC-сервер, слушающий сокет
        // /var/run/zae/helper.sock, реализуется в M2; на этом этапе
        // помощник подтверждает запуск и держит процесс живым, чтобы
        // launchd не перезапускал его в цикле.
        std::cout << "zae-helper: запуск в режиме LaunchDaemon\n";
        std::cout << "zae-helper: IPC-сервер будет реализован в M2\n";
        while (true) {
            std::this_thread::sleep_for(std::chrono::hours(1));
        }
    }

    if (command == "--allowed-directives") {
        for (const auto& directive : zae::core::allowedDirectives()) {
            std::cout << directive << '\n';
        }
        return 0;
    }

    if (command == "--check-config") {
        if (argc < 3) {
            std::cerr << "Укажите путь к конфигурации\n";
            return 1;
        }

        std::ifstream config(argv[2]);
        if (!config) {
            std::cerr << "Не удалось открыть файл: " << argv[2] << '\n';
            return 1;
        }

        const std::string contents((std::istreambuf_iterator<char>(config)),
                                   std::istreambuf_iterator<char>());

        const auto result = zae::core::validateConfig(contents);
        if (!result.valid) {
            std::cerr << result.error << '\n';
            return 1;
        }

        std::cout << "Конфигурация корректна\n";
        return 0;
    }

    printUsage();
    return 1;
}
