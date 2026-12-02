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
            }
            description = "ZAE — OpenVPN client"
            vendor = "YokiToki"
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
