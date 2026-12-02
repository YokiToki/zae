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

compose.desktop {
    application {
        mainClass = "io.github.yokitoki.zae.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = "ZAE"
            packageVersion = "0.1.0"
            description = "ZAE — OpenVPN client"
            vendor = "YokiToki"
        }
    }
}
