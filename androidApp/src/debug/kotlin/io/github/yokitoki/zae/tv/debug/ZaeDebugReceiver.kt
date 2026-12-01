package io.github.yokitoki.zae.tv.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.yokitoki.zae.tv.vpn.ZaeVpnService

/**
 * Отладочный получатель широковещательных сообщений для E2E-проверок.
 *
 * Собирается только в debug-варианте (source set `debug`) и в релиз не
 * попадает. Позволяет поднять туннель из adb, не дожидаясь UI:
 *
 * ```
 * adb shell am broadcast -a io.github.yokitoki.zae.tv.CONNECT \
 *     --es config /sdcard/client.ovpn \
 *     --es user zae --es pass zae-test
 * ```
 *
 * Состояние сессии, события и счётчики пишутся сервисом в logcat тегом
 * `ZaeVpn`.
 */
class ZaeDebugReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ZaeVpnService.ACTION_CONNECT,
            ZaeVpnService.ACTION_DISCONNECT,
            -> {
                // Сервис поднимает foreground-режим в onStartCommand, поэтому
                // запускается через startForegroundService. Android 12+
                // запрещает запуск сервисов из фона, поэтому перед
                // broadcast приложение должно быть запущено (см.
                // docs/testing.md).
                context.startForegroundService(
                    intent.setClass(context, ZaeVpnService::class.java),
                )
                Log.i(TAG, "Передано сервису действие ${intent.action}")
            }

            ACTION_REVOKE -> {
                // Вызов системного колбэка отзыва разрешения VPN. На образах
                // Android TV экрана настроек VPN нет, поэтому отзыв
                // имитируется напрямую.
                val service = ZaeVpnService.instance
                if (service == null) {
                    Log.w(TAG, "Сервис не запущен — отзыв не требуется")
                } else {
                    service.onRevoke()
                    Log.i(TAG, "Вызван onRevoke")
                }
            }

            else -> Log.w(TAG, "Неизвестное действие: ${intent.action}")
        }
    }

    private companion object {
        const val TAG = "ZaeE2E"

        /** Действие: вызвать системный колбэк отзыва разрешения VPN. */
        const val ACTION_REVOKE = "io.github.yokitoki.zae.tv.REVOKE"
    }
}
