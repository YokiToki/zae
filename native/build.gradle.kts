plugins {
    base
}

/**
 * Модуль `native` не содержит JVM-кода: он оркестрирует нативную сборку.
 *
 * CMake — единственный источник правды; Gradle только запускает CMake и кэширует результат.
 */

val nativeDir = layout.projectDirectory

/**
 * Конфигурация CMake-проекта для macOS (Apple Silicon).
 *
 * Отдельная задача от сборки: конфигурация перегенерирует build-системы
 * и должна выполняться до `--build`, но не считается изменением,
 * требующим пересборки всех объектных файлов.
 */
val configureNativeMacos by tasks.registering(Exec::class) {
    group = "native"
    description = "Конфигурирует CMake-проект нативного слоя для macOS arm64."

    workingDir = nativeDir.asFile
    commandLine("cmake", "--preset", "macos-arm64")

    inputs.file(nativeDir.file("CMakeLists.txt"))
    inputs.file(nativeDir.file("CMakePresets.json"))
    inputs.dir(nativeDir.dir("cmake"))
    inputs.dir(nativeDir.dir("core"))
    inputs.dir(nativeDir.dir("helper"))
    inputs.dir(nativeDir.dir("jni"))
    // Подмодуль с исходниками ядра — вход для конфигурации: без него
    // CMake прервёт работу с понятной диагностикой.
    inputs.dir(nativeDir.dir("openvpn3"))
    inputs.file(nativeDir.file("deps/versions.cmake"))

    outputs.file(nativeDir.file("build/macos-arm64/CMakeCache.txt"))
}

/**
 * Сборка нативного слоя для macOS (Apple Silicon).
 */
val buildNativeMacos by tasks.registering(Exec::class) {
    group = "native"
    description = "Собирает нативный слой (ядро OpenVPN 3 Core, helper, JNI) для macOS arm64."

    dependsOn(configureNativeMacos)

    workingDir = nativeDir.asFile
    commandLine("cmake", "--build", "--preset", "macos-arm64")

    inputs.dir(nativeDir.dir("core"))
    inputs.dir(nativeDir.dir("helper"))
    inputs.dir(nativeDir.dir("jni"))
    inputs.dir(nativeDir.dir("cmake"))
    inputs.file(nativeDir.file("CMakeLists.txt"))
    inputs.file(nativeDir.file("CMakePresets.json"))
    inputs.dir(nativeDir.dir("openvpn3"))

    outputs.dir(nativeDir.dir("build/macos-arm64"))
}
