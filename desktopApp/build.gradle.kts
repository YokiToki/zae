import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.ui)
    // Локальные ресурсы desktopApp: строки macOS-интерфейса, которых нет
    // в общих ресурсах :shared.
    implementation(compose.components.resources)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    // Драйвер SQLite для локальной базы метаданных профилей.
    implementation(libs.sqldelight.sqlite.driver)
    testImplementation(kotlin("test"))
    // Проверки интерфейса рисуют настоящий Compose: так видно, что
    // экран действительно собирается и показывает нужные надписи.
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

kotlin {
    jvmToolchain(17)
}

compose.resources {
    // Пакет локальных ресурсов macOS-модуля: общие ресурсы :shared не
    // меняются, недостающие строки живут здесь.
    packageOfResClass = "io.github.yokitoki.zae.desktop.resources"
    generateResClass = org.jetbrains.compose.resources.ResourcesExtension.ResourceClassGeneration.Always
}

// Semver-версия релиза: единый источник — gradle.properties
// (см. docs/release-process.md, раздел «Схема версионирования»).
val zaeSemver: String = providers.gradleProperty("zae.version").get()

// Версия пакета macOS.
//
// jpackage записывает номер версии в CFBundleShortVersionString и требует,
// чтобы первая цифра была больше нуля, поэтому версии ветки 0.x в самом
// пакете выражены как "1.<minor>.<patch>". Настоящая semver-версия релиза
// остаётся в имени файла DMG, в версиях модулей Gradle, в versionName APK
// и в контрольных суммах артефактов.
val zaeSemverParts = zaeSemver.split(".")
val macPackageVersion: String =
    if (zaeSemverParts.size == 3 && zaeSemverParts[0].toInt() == 0) {
        "1.${zaeSemverParts[1]}.${zaeSemverParts[2]}"
    } else {
        zaeSemver
    }

compose.desktop {
    application {
        mainClass = "io.github.yokitoki.zae.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "ZAE"
            packageVersion = macPackageVersion
            // Номер сборки пакета (CFBundleVersion) — настоящая semver-версия
            // релиза: она попадает в Info.plist приложения.
            macOS {
                packageBuildVersion = zaeSemver

                // Минимальная версия системы: по умолчанию Compose ставит
                // 10.13, а приложению нужен macOS 13.0.
                minimumSystemVersion = "13.0"

                // Иконка приложения: знак ZAE на подложке фирменного цвета.
                // Без неё в Dock и Finder показывается стандартный знак
                // Compose. Файл собирается из исходного вектора скриптом
                // `tools/make-app-icon.sh` и лежит в репозитории, чтобы
                // сборка не зависела от наличия средств рисования.
                iconFile.set(file("icons/zae.icns"))
            }
            description = "ZAE — OpenVPN client"
            vendor = "YokiToki"

            // Модули runtime собранного приложения.
            //
            // Compose определяет состав модулей по зависимостям приложения,
            // но модуль java.sql в список не попадает: он нужен не на
            // уровне классов, а на уровне JDBC. Драйвер SQLite (SQLDelight)
            // работает через JDBC, и без java.sql упакованное приложение
            // падает при открытии базы с NoClassDefFoundError.
            modules(
                "java.base",
                "java.datatransfer",
                "java.desktop",
                "java.logging",
                "java.prefs",
                "java.sql",
                "java.xml",
                "jdk.crypto.ec",
            )
        }
    }
}

// Имя файла DMG должно совпадать с версией релиза: ZAE-0.1.0.dmg.
//
// Номер версии, который jpackage записывает в CFBundleShortVersionString,
// обязан начинаться с 1, поэтому пакет версии 0.x собирается как
// "1.<minor>.<patch>", а готовый образ переименовывается. Содержимое DMG
// при этом не меняется.
val renameDmg by tasks.registering {
    group = "compose desktop (native)"
    description = "Переименовывает DMG так, чтобы имя файла содержало semver-версию релиза."
    dependsOn(tasks.matching { it.name == "packageDmg" })

    val dmgDirectory = layout.buildDirectory.dir("compose/binaries/main/dmg")
    val packageVersionValue = macPackageVersion
    val releaseVersion = zaeSemver

    doLast {
        if (packageVersionValue == releaseVersion) {
            return@doLast
        }
        val directory = dmgDirectory.get().asFile
        val source = directory.resolve("ZAE-$packageVersionValue.dmg")
        val target = directory.resolve("ZAE-$releaseVersion.dmg")
        if (source.isFile && !target.exists()) {
            source.renameTo(target)
        }
    }
}

tasks.matching { it.name == "packageDmg" }.configureEach {
    finalizedBy(renameDmg)
}

// Доступ к локальной сети на macOS 15 и новее.
//
// Приложение обнаруживает соседние устройства по mDNS и поднимает веб-сервер
// для передачи файла конфигурации. Обе операции обращаются к локальной сети,
// поэтому macOS 15 запрашивает у пользователя разрешение и блокирует доступ,
// если в Info.plist нет ключа NSLocalNetworkUsageDescription.
//
// Compose Multiplatform не умеет дописывать произвольные ключи в Info.plist,
// поэтому ключи добавляются в собранный пакет после createDistributable и до
// упаковки в DMG.
val macosInfoPlist by tasks.registering {
    group = "compose desktop (native)"
    description = "Добавляет в Info.plist ключи доступа к локальной сети (macOS 15+)."
    dependsOn("createDistributable")

    val appDirectory = layout.buildDirectory.dir("compose/binaries/main/app/ZAE.app")
    val plistBuddy = "/usr/libexec/PlistBuddy"
    val localNetworkUsage =
        "ZAE ищет соседние устройства в локальной сети, чтобы сопоставить их " +
            "без ввода адреса, и поднимает локальный веб-сервер для передачи " +
            "файла конфигурации."

    doLast {
        val plist = appDirectory.get().asFile.resolve("Contents/Info.plist")
        if (!plist.isFile) {
            logger.warn("Info.plist не найден: ${plist.absolutePath}")
            return@doLast
        }
        if (!File(plistBuddy).canExecute()) {
            logger.warn("PlistBuddy не найден: ${plistBuddy}")
            return@doLast
        }

        // Ключи добавляются с заменой: повторный прогон не должен оставлять
        // старые значения. PlistBuddy требует существующий ключ для Set, а
        // Delete ругается на отсутствующий, поэтому удаление выполняется
        // отдельно и его ошибка не считается сбоем.
        fun plistBuddy(command: String, ignoreFailure: Boolean = false) {
            val process =
                ProcessBuilder(plistBuddy, "-c", command, plist.absolutePath).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            val exitCode = process.waitFor()
            if (exitCode != 0 && !ignoreFailure) {
                throw GradleException("PlistBuddy не выполнил команду «${command}»: ${output.trim()}")
            }
        }

        plistBuddy("Delete :NSLocalNetworkUsageDescription", ignoreFailure = true)
        plistBuddy("Add :NSLocalNetworkUsageDescription string ${localNetworkUsage}")
        plistBuddy("Delete :NSBonjourServices", ignoreFailure = true)
        plistBuddy("Add :NSBonjourServices array")
        plistBuddy("Add :NSBonjourServices:0 string _zae._tcp")

        logger.lifecycle("В Info.plist добавлены ключи доступа к локальной сети")
    }
}

tasks.matching { it.name == "packageDmg" }.configureEach {
    dependsOn(macosInfoPlist)
}
