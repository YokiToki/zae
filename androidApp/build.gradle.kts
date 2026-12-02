plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(compose.runtime)
    implementation(compose.foundation)
    implementation(compose.material3)
    implementation(compose.ui)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.tv.foundation)
    // Драйвер SQLite для локальной базы метаданных профилей.
    implementation(libs.sqldelight.android.driver)
    // Модульные тесты платформенного слоя: правила VPN-сервиса проверяются
    // без устройства и без ядра.
    testImplementation(libs.junit)
    testImplementation(kotlin("test"))
    // Вариант kotlin-test для JUnit: он даёт аннотацию @Test и
    // проверки в стиле kotlin.test.
    testImplementation(kotlin("test-junit"))
}

android {
    namespace = "io.github.yokitoki.zae.tv"
    // Минорная версия 37.1 обязательна: библиотеки Compose 1.13 требуют
    // android-37.1, и `:shared` публикует это требование в метаданных AAR.
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }

    // Версия NDK, которой собирается нативная библиотека libzae.so.
    ndkVersion = libs.versions.android.ndk.get()

    defaultConfig {
        applicationId = "io.github.yokitoki.zae.tv"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        // Номер сборки — единый источник `zae.build` в gradle.properties:
        // он растёт от релиза к релизу и позволяет обновлять установленное
        // приложение поверх предыдущей версии.
        versionCode = providers.gradleProperty("zae.build").get().toInt()
        // Имя версии совпадает с версией всех модулей проекта
        // ("<semver>+<короткий хеш коммита>"), см. docs/release-process.md.
        versionName = project.version.toString()

        // ABI, для которых собирается нативный слой (libzae.so).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    // Подпись релизной сборки.
    //
    // Ключ лежит вне репозитория и задаётся переменными окружения:
    //   ZAE_KEYSTORE_PATH      — путь к файлу keystore
    //   ZAE_KEYSTORE_PASSWORD  — пароль к хранилищу
    //   ZAE_KEY_ALIAS          — псевдоним ключа
    //   ZAE_KEY_PASSWORD       — пароль ключа
    //
    // Если переменные не заданы, release-сборка собирается без подписи
    // (unsigned APK): сборка при этом не падает, а пригодность APK для
    // публикации проверяется отдельно.
    signingConfigs {
        create("release") {
            val keystorePath = providers.environmentVariable("ZAE_KEYSTORE_PATH").orNull
            val keystorePassword = providers.environmentVariable("ZAE_KEYSTORE_PASSWORD").orNull
            val keyAlias = providers.environmentVariable("ZAE_KEY_ALIAS").orNull
            val keyPassword = providers.environmentVariable("ZAE_KEY_PASSWORD").orNull
            if (keystorePath != null && keystorePassword != null && keyAlias != null) {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword ?: keystorePassword
            }
        }
    }

    // Сборка нативной библиотеки libzae.so через AGP.
    //
    // AGP использует собственный toolchain-файл NDK, а не
    // native/cmake/toolchains/android.cmake: пресеты CMakePresets.json при
    // сборке из Gradle не применяются.
    externalNativeBuild {
        cmake {
            path = file("../native/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // Нативные библиотеки упаковываются без legacy-раскладки (extractNativeLibs=false),
    // чтобы APK был совместим с требованием выравнивания под 16 КБ страницу.
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    buildTypes {
        release {
            // Релизная сборка сжимается: R8 удаляет неиспользуемый код,
            // а shrinkResources — неиспользуемые ресурсы.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Отладочные флаги в релизной сборке запрещены: манифест
            // собирается без android:debuggable.
            isDebuggable = false
            // Подпись применяется только при заданных переменных окружения
            // с ключом релиза; иначе APK остаётся неподписанным.
            val releaseSigningConfig = signingConfigs.findByName("release")
            if (releaseSigningConfig?.storeFile != null) {
                signingConfig = releaseSigningConfig
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    jvmToolchain(17)
}
