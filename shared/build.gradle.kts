import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
    alias(libs.plugins.sqldelight)
}

kotlin {
    android {
        namespace = "io.github.yokitoki.zae.shared"
        // Минорная версия нужна библиотекам Compose 1.13: они требуют
        // android-37.1, а не android-37.0.
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()

        // В AGP 9 обработка ресурсов у KMP-библиотеки выключена по
        // умолчанию ради скорости сборки. Без этого ресурсы Compose
        // Multiplatform не попадают в AAR, и приложение падает в рантайме
        // с MissingResourceException.
        androidResources {
            enable = true
        }

        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }

        // Хост-тесты нужны, чтобы доменный код проверялся и на Android TV:
        // `:shared:testDebugUnitTest`.
        withHostTest {}
    }

    jvm("desktop") {
        // Версия байт-кода фиксируется явно: без этого класс-файлы
        // собираются под JDK Gradle-демона, а приложение со своим
        // toolchain (JDK 17) их не читает.
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    sourceSets {
        // Общий код для обеих JVM-платформ: Android TV и macOS.
        // Файловые операции одинаковы, дублировать их в двух модулях незачем.
        val jvmShared by creating {
            dependsOn(commonMain.get())
        }

        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            // Ресурсы публикуются через `api`: приложения платформ
            // обращаются к общим строкам по сгенерированному классу.
            api(compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.sqldelight.runtime)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.androidx.core.ktx)
            implementation(libs.sqldelight.android.driver)
        }
        androidMain.get().dependsOn(jvmShared)
        val desktopMain by getting {
            dependsOn(jvmShared)
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.kotlinx.coroutines.swing)
                implementation(libs.sqldelight.sqlite.driver)
                // JmDNS используется только на macOS: библиотека тянет
                // slf4j и несовместима с Android-сборкой, поэтому она
                // подключена к desktop-источникам, а не к общим.
                implementation(libs.jmdns)
            }
        }
        getByName("desktopTest").dependencies {
            // Тесты общих компонентов: они рендерятся настоящим Compose,
            // поэтому проверка ловит ошибки разметки и темы.
            @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
            implementation(compose.uiTest)
        }
    }
}

compose.resources {
    // Пакет сгенерированных ресурсов задаётся явно: по умолчанию он
    // строится из имени корневого проекта и не совпадает с namespace
    // общего модуля.
    packageOfResClass = "io.github.yokitoki.zae.shared.resources"
    generateResClass = org.jetbrains.compose.resources.ResourcesExtension.ResourceClassGeneration.Always
    // Ресурсы нужны за пределами модуля: приложения платформ обращаются
    // к общим строкам через сгенерированный класс.
    publicResClass = true
}

sqldelight {
    databases {
        create("ZaeDatabase") {
            packageName.set("io.github.yokitoki.zae.shared.db")
            // Схема выводится из файлов миграций: `1.sqm` создаёт первую
            // версию, `2.sqm` переводит её во вторую. Так история схемы
            // хранится в одном месте и не может разойтись с запросами.
            deriveSchemaFromMigrations.set(true)
        }
    }
}
