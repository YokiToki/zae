# Правила R8/ProGuard для релизной сборки Android (minify + shrinkResources).
#
# Задача — не допустить, чтобы сжатие сломало места, где JVM обращается к
# коду по имени, а не по прямой ссылке: JNI-мост к нативному ядру,
# сериализаторы kotlinx.serialization и сгенерированные классы SQLDelight.

# --- JNI-мост к нативному ядру ---------------------------------------------
#
# Нативный код (native/jni/zae_jni.cpp) обращается к классу по имени:
#   Java_io_github_yokitoki_zae_tv_native_ZaeNative_*  — нативные методы,
#   а внутри nativeInit() — к статическим методам protectSocket,
#   socketProtectorReady и createTunnelInterface того же класса.
# Если R8 переименует класс или методы, JVM не найдёт их и вызов
# завершится UnsatisfiedLinkError. Поэтому имя класса и его члены
# сохраняются как есть.
-keep class io.github.yokitoki.zae.tv.native.ZaeNative {
    *;
}

# Подстраховка для любых других классов с нативными методами.
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# --- kotlinx.serialization ---------------------------------------------------
#
# Сериализаторы создаются лениво и обращаются к ним по имени класса
# (kotlinx.serialization.internal.Platform.serializerByName), поэтому
# сгенерированные сериализаторы и их классы-объекты нужно сохранить.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    static **$* *;
}

-keep,includedescriptorclasses class io.github.yokitoki.zae.shared.**$$serializer { *; }

# Сериализуемые модели общего модуля: имена полей в JSON сохраняются.
-keepclassmembers class io.github.yokitoki.zae.shared.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.yokitoki.zae.shared.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# --- SQLDelight --------------------------------------------------------------
#
# SQLDelight генерирует классы запросов и драйверы: они обращаются к
# сгенерированным классам по имени, поэтому имена сохраняются.
-keep class io.github.yokitoki.zae.shared.db.** { *; }
-keep class io.github.yokitoki.zae.tv.db.** { *; }

# --- Compose и ресурсы ------------------------------------------------------
#
# Compose Multiplatform и androidx поставляют собственные правила
# (consumer rules), отдельных правил для них не требуется. Сохраняются
# только классы, к которым обращается нативный код.
-keep class androidx.compose.** { *; }
-dontwarn androidx.compose.**
