package io.github.yokitoki.zae.tv.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Разрешение на поиск соседних устройств.
 *
 * На Android 13 (API 33) и новее поиск устройств по mDNS требует
 * разрешения `NEARBY_WIFI_DEVICES`: без него поиск не запускается, а
 * приложение получает отказ. На более старых версиях разрешения нет, и
 * поиск работает через доступ к состоянию Wi-Fi — поэтому там ничего
 * спрашивать не нужно.
 */

/**
 * Требуется ли разрешение на поиск устройств.
 *
 * @param sdkInt версия Android API.
 * @return true, если разрешение нужно запросить во время работы.
 */
internal fun requiresNearbyWifiPermission(sdkInt: Int): Boolean =
    sdkInt >= Build.VERSION_CODES.TIRAMISU

/**
 * Проверяет, выдано ли разрешение на поиск устройств.
 *
 * @param context контекст приложения.
 * @return true, если разрешение выдано.
 */
internal fun hasNearbyWifiPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.NEARBY_WIFI_DEVICES,
    ) == PackageManager.PERMISSION_GRANTED
