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
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    // Драйвер SQLite для локальной базы метаданных профилей.
    implementation(libs.sqldelight.sqlite.driver)
}

kotlin {
    jvmToolchain(17)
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
