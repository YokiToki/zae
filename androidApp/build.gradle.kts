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
        versionCode = 1
        versionName = "0.1.0"

        // ABI, для которых собирается нативный слой (libzae.so).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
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
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
