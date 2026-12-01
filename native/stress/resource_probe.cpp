// Реализация измерения числа файловых дескрипторов и резидентной памяти.
//
// macOS использует libproc (`proc_pidinfo`) и Mach (`task_info`),
// Linux — `/proc/self/fd` и `/proc/self/statm`.

#include "resource_probe.hpp"

#if defined(__APPLE__)
#include <libproc.h>
#include <mach/mach.h>
#include <mach/task_info.h>
#include <sys/proc_info.h>
#include <unistd.h>
#elif defined(__linux__)
#include <dirent.h>
#include <unistd.h>
#endif

#include <cstdio>
#include <vector>

namespace zae::stress {

int openFileDescriptorCount() {
#if defined(__APPLE__)
    // Первый вызов сообщает размер буфера, необходимого для списка
    // дескрипторов (в байтах). Второй вызов записывает в буфер сами
    // записи и возвращает количество ЗАПИСАННЫХ БАЙТ, поэтому число
    // дескрипторов получается делением на размер одной записи.
    int required = proc_pidinfo(getpid(), PROC_PIDLISTFDS, 0, nullptr, 0);
    if (required <= 0) {
        return -1;
    }

    // Запас на дескрипторы, открытые между двумя вызовами.
    const int capacity = required / static_cast<int>(sizeof(struct proc_fdinfo)) + 64;
    std::vector<struct proc_fdinfo> entries(static_cast<std::size_t>(capacity));

    for (int attempt = 0; attempt < 3; ++attempt) {
        const int written = proc_pidinfo(getpid(), PROC_PIDLISTFDS, 0, entries.data(),
                                         static_cast<int>(entries.size() *
                                                          sizeof(struct proc_fdinfo)));
        if (written < 0) {
            return -1;
        }
        // Буфер заполнен целиком: дескрипторов больше, чем поместилось.
        if (written == static_cast<int>(entries.size() * sizeof(struct proc_fdinfo))) {
            entries.resize(entries.size() * 2);
            continue;
        }
        return written / static_cast<int>(sizeof(struct proc_fdinfo));
    }

    return -1;
#elif defined(__linux__)
    // Каталог /proc/self/fd содержит по одной записи на каждый открытый
    // дескриптор. Сам каталог тоже открыт, поэтому его запись («.», «..»)
    // не учитывается.
    DIR* directory = opendir("/proc/self/fd");
    if (directory == nullptr) {
        return -1;
    }

    int count = 0;
    while (const dirent* entry = readdir(directory)) {
        const char* name = entry->d_name;
        const bool dot = (name[0] == '.');
        const bool dotDot = (dot && name[1] == '.' && name[2] == '\0');
        if (dot && (name[1] == '\0' || dotDot)) {
            continue;
        }
        ++count;
    }
    closedir(directory);
    return count;
#else
    return -1;
#endif
}

std::uint64_t residentMemoryBytes() {
#if defined(__APPLE__)
    mach_task_basic_info_data_t info{};
    mach_msg_type_number_t count = MACH_TASK_BASIC_INFO_COUNT;
    const kern_return_t result = task_info(mach_task_self(), MACH_TASK_BASIC_INFO,
                                           reinterpret_cast<task_info_t>(&info), &count);
    if (result != KERN_SUCCESS) {
        return 0;
    }
    return static_cast<std::uint64_t>(info.resident_size);
#elif defined(__linux__)
    // /proc/self/statm: «размер образа, резидентные страницы, …» в страницах.
    std::FILE* file = std::fopen("/proc/self/statm", "r");
    if (file == nullptr) {
        return 0;
    }

    unsigned long totalPages = 0;
    unsigned long residentPages = 0;
    const int parsed = std::fscanf(file, "%lu %lu", &totalPages, &residentPages);
    std::fclose(file);
    if (parsed != 2) {
        return 0;
    }

    const long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) {
        return 0;
    }
    return static_cast<std::uint64_t>(residentPages) * static_cast<std::uint64_t>(pageSize);
#else
    return 0;
#endif
}

const char* resourceProbeName() {
#if defined(__APPLE__)
    return "libproc (proc_pidinfo) + Mach (task_info)";
#elif defined(__linux__)
    return "/proc/self/fd + /proc/self/statm";
#else
    return "не поддерживается";
#endif
}

} // namespace zae::stress
