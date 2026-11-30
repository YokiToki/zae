# JNI-обвязка для Android.
#
# Собирается в разделяемую библиотеку libzae.so, которая входит в APK.

add_library(zae SHARED
    zae_jni.cpp
)

target_include_directories(zae PRIVATE
    "${CMAKE_CURRENT_SOURCE_DIR}/../core/include"
)

target_link_libraries(zae PRIVATE zae_core)

target_compile_features(zae PRIVATE cxx_std_20)

set_target_properties(zae PROPERTIES
    OUTPUT_NAME "zae"
)
