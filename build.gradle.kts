plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinAndroid) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.androidLibrary) apply false
    alias(libs.plugins.androidKotlinMultiplatformLibrary) apply false
}

// ---------------------------------------------------------------------------
// Единый источник версии.
//
// Схема версионирования: semver + номер сборки + короткий хеш коммита.
// Описание — в docs/release-process.md, раздел «Схема версионирования».
//
//   zae.version — semver без префикса "v" (MAJOR.MINOR.PATCH).
//                 Тег релиза равен "v" + zae.version.
//   zae.build  — номер сборки (целое, растёт монотонно). В Android это
//                 versionCode, в релизе — порядковый номер сборки.
//
// Полная строка версии: "<zae.version>+<короткий хеш коммита>",
// например "0.1.0+abc1234". Если git недоступен (нет репозитория, нет
// бинарника), суффикс не добавляется и версия равна zae.version.
// ---------------------------------------------------------------------------

/** Semver-версия релиза (без префикса "v"). */
val zaeSemver: String = providers.gradleProperty("zae.version").get()

/** Номер сборки: целое число, растёт от релиза к релизу. */
val zaeBuildNumber: Int = providers.gradleProperty("zae.build").get().toInt()

/**
 * Короткий хеш текущего коммита (7 символов) либо null, если git недоступен.
 *
 * Значение читается через providers.exec: при повторном использовании
 * конфигурационного кэша Gradle перепроверяет вывод команды, поэтому новый
 * коммит не останется со старым хешем в версии.
 */
val gitCommitHash: String? = runCatching {
    providers.exec {
        commandLine("git", "rev-parse", "--short", "HEAD")
        workingDir(rootDir)
        isIgnoreExitValue = true
    }.standardOutput.asText.get().trim()
}.getOrNull()?.takeIf { it.isNotEmpty() }

/** Полная строка версии релиза: semver + метаданные сборки с хешем. */
val zaeFullVersion: String =
    if (gitCommitHash != null) "$zaeSemver+$gitCommitHash" else zaeSemver

allprojects {
    group = "zae"
    // Версия одинакова во всех модулях: она вычисляется один раз здесь.
    version = zaeFullVersion
}

/**
 * Версии всех модулей для вывода задачи printVersion.
 * Снимок делается на этапе конфигурации, чтобы задача не зависела от
 * объекта Project во время выполнения (конфигурационный кэш).
 */
val moduleVersions: Map<String, String> =
    subprojects.associate { it.name to it.version.toString() }

allprojects {
    // Имя модуля и его версия фиксируются при конфигурации.
    // Значения копируются в локальные переменные: так замыкание задачи не
    // ссылается на объект скрипта и остаётся совместимым с конфигурационным
    // кэшем.
    val moduleName = name
    val moduleVersion = version.toString()
    val semver = zaeSemver
    val buildNumber = zaeBuildNumber
    val commit = gitCommitHash
    val tag = "v$zaeSemver"
    val versions = moduleVersions

    tasks.register("printVersion") {
        group = "versioning"
        description = "Печатает версию релиза ZAE и версии всех модулей."

        doLast {
            println("version=$moduleVersion")
            println("semver=$semver")
            println("build=$buildNumber")
            println("commit=${commit ?: "unknown"}")
            println("tag=$tag")
            versions.forEach { (module, moduleVer) ->
                println("module:$module=$moduleVer")
            }
        }
    }
}
