package io.github.yokitoki.zae.tv.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.yokitoki.zae.tv.native.SocketProtector
import io.github.yokitoki.zae.tv.native.ZaeNative
import java.io.File
import java.io.IOException

/**
 * Системный VPN-сервис Android.
 *
 * Сервис отвечает за три вещи:
 *  * создание тун-интерфейса через [VpnService.Builder] и передачу
 *    дескриптора в нативное ядро;
 *  * защиту транспортных сокетов ядра от маршрутизации через сам VPN
 *    (вызов [VpnService.protect]);
 *  * корректное завершение сессии при отзыве разрешения VPN
 *    ([onRevoke]) или уничтожении сервиса.
 */
class ZaeVpnService : VpnService() {

    private var sessionId: String? = null
    private var logThread: Thread? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        // Пока сервис жив, транспортные сокеты ядра защищаются.
        SocketProtector.install { fd -> protect(fd) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        when (intent?.action) {
            ACTION_CONNECT -> handleConnect(intent)
            ACTION_DISCONNECT -> stopSession()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    /**
     * Поднимает туннель по данным из intent.
     *
     * Используется отладочным получателем широковещательных сообщений,
     * чтобы запускать подключение из adb.
     */
    private fun handleConnect(intent: Intent) {
        val configPath = intent.getStringExtra(EXTRA_CONFIG)
        if (configPath.isNullOrBlank()) {
            Log.e(TAG, "Не задан параметр $EXTRA_CONFIG")
            return
        }

        val config = try {
            File(configPath).readText()
        } catch (e: IOException) {
            Log.e(TAG, "Не удалось прочитать профиль $configPath", e)
            return
        }

        val spec = VpnSpec(
            sessionName = "zae",
            address = intent.getStringExtra(EXTRA_ADDRESS) ?: "10.8.0.2",
            prefixLength = intent.getIntExtra(EXTRA_PREFIX, 24),
            mtu = 1500,
            dnsServers = intent.getStringExtra(EXTRA_DNS)?.let { listOf(it) } ?: emptyList(),
            routes = listOf("0.0.0.0" to 0),
            allowLocalLanAccess = true,
        )

        val id = startTunnel("e2e", config, spec)
        if (id == null) {
            Log.e(TAG, "Не удалось создать тун-интерфейс")
            return
        }
        Log.i(TAG, "Сессия создана: $id")

        val user = intent.getStringExtra(EXTRA_USER)
        if (!user.isNullOrBlank()) {
            ZaeNative.provideCredentials(id, user, intent.getStringExtra(EXTRA_PASS).orEmpty())
            Log.i(TAG, "Учётные данные переданы")
        }

        val response = intent.getStringExtra(EXTRA_RESPONSE)
        pendingResponse = response

        startSessionLog(id)
    }

    /**
     * Ответ на динамический challenge, который сервер прислал после
     * подключения.
     *
     * Заполняется при старте сессии; используется, когда ядро сообщает о
     * запросе учётных данных.
     */
    private var pendingResponse: String? = null

    /**
     * Периодически пишет состояние сессии, события и счётчики в журнал.
     *
     * Нужен для диагностики: ядро работает в собственном потоке, а состояние
     * сессии иначе не видно ни в интерфейсе, ни в системном журнале.
     */
    private fun startSessionLog(sessionId: String) {
        logThread?.interrupt()
        val thread = Thread {
            var lastState = -1
            while (!Thread.currentThread().isInterrupted) {
                try {
                    val state = ZaeNative.sessionState(sessionId)
                    if (state != lastState) {
                        lastState = state
                        Log.i(TAG, "Состояние: ${stateName(state)}")
                    }
                    ZaeNative.pollEvents(sessionId).forEach { event ->
                        Log.i(TAG, "Событие: $event")
                        handleEvent(sessionId, event)
                    }
                    val stats = ZaeNative.sessionStats(sessionId)
                    if (stats.size >= 2) {
                        Log.i(TAG, "Счётчики: в=${stats[0]} out=${stats[1]}")
                    }
                    Thread.sleep(1000)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return@Thread
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        logThread = thread
    }

    /**
     * Реагирует на событие ядра.
     *
     * Формат события: `kind|state|isDynamic|challenge|message`, где kind —
     * порядковый номер [io.github.yokitoki.zae.tv.native] (0 — изменение
     * состояния, 1 — запрос учётных данных, 2 — журнал, 3 — статистика,
     * 4 — ошибка).
     */
    private fun handleEvent(sessionId: String, event: String) {
        val parts = event.split('|')
        if (parts.firstOrNull() != KIND_AUTH_REQUIRED) return

        val challenge = parts.getOrNull(3).orEmpty()
        if (challenge.isBlank()) {
            // Запрос логина и пароля: он уже отправлен через
            // provideCredentials, отвечать нечем.
            return
        }
        Log.i(TAG, "Запрошены учётные данные: $challenge")

        val response = pendingResponse
        if (!response.isNullOrBlank()) {
            ZaeNative.provideChallengeResponse(sessionId, response)
            pendingResponse = null
            Log.i(TAG, "Ответ на challenge передан")
        }
    }

    private fun stateName(state: Int): String = when (state) {
        0 -> "Отключено"
        1 -> "Подключение"
        2 -> "Подключено"
        3 -> "Отключение"
        4 -> "Ошибка"
        else -> "Неизвестно ($state)"
    }

    override fun onRevoke() {
        // Пользователь или система отозвали разрешение VPN: сессию нужно
        // закрыть, иначе транспорт останется в туннеле.
        Log.i(TAG, "Разрешение VPN отозвано")
        stopSession()
        super.onRevoke()
    }

    override fun onDestroy() {
        stopSession()
        logThread?.interrupt()
        SocketProtector.remove()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /**
     * Поднимает туннель по профилю.
     *
     * @param profileId идентификатор профиля.
     * @param config текст профиля `.ovpn`.
     * @param spec параметры тун-интерфейса, вычисленные из профиля.
     * @return идентификатор созданной сессии либо null, если не удалось
     *   подготовить интерфейс.
     */
    fun startTunnel(profileId: String, config: String, spec: VpnSpec): String? {
        stopSession()

        // Пакет должен быть «подготовлен» системой: без этого establish()
        // возвращает null, даже если разрешение на VPN выдано.
        val consent = VpnService.prepare(this)
        if (consent != null) {
            Log.w(TAG, "Требуется подтверждение разрешения VPN")
            return null
        }

        val builder = Builder()
        builder.setSession(spec.sessionName)
        builder.setMtu(spec.mtu)
        builder.addAddress(spec.address, spec.prefixLength)
        spec.dnsServers.forEach { builder.addDnsServer(it) }
        spec.routes.forEach { (network, prefix) -> builder.addRoute(network, prefix) }
        if (!spec.allowLocalLanAccess) {
            builder.addDisallowedApplication(packageName)
        }

        val descriptor: ParcelFileDescriptor = builder.establish()
            ?: return null

        // Дескриптор передаётся нативному ядру: detachFd() отдаёт владение
        // дескриптором, поэтому ParcelFileDescriptor закрывается без
        // повторного закрытия того же дескриптора.
        val fd = descriptor.detachFd()
        descriptor.close()

        val id = ZaeNative.createSession(profileId, config, fd)
        sessionId = id
        return id
    }

    /** Останавливает активную сессию. */
    fun stopSession() {
        val id = sessionId ?: return
        sessionId = null
        ZaeNative.stopSession(id)
    }

    /** Текущая сессия, если она есть. */
    fun currentSession(): String? = sessionId

    private fun startForegroundNotification() {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(io.github.yokitoki.zae.tv.R.string.vpn_notification_title))
            .setContentText(getString(io.github.yokitoki.zae.tv.R.string.vpn_notification_text))
            .setSmallIcon(io.github.yokitoki.zae.tv.R.drawable.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(io.github.yokitoki.zae.tv.R.string.vpn_notification_channel),
            NotificationManager.IMPORTANCE_LOW,
        )
        manager.createNotificationChannel(channel)
    }

    companion object {
        /**
         * Живой экземпляр сервиса.
         *
         * Нужен отладочному получателю широковещательных сообщений, чтобы
         * вызвать системный колбэк [onRevoke] без экрана настроек VPN
         * (на образах Android TV такого экрана нет).
         */
        @Volatile
        var instance: ZaeVpnService? = null
            private set

        const val CHANNEL_ID = "zae_vpn"
        const val NOTIFICATION_ID = 1001
        const val TAG = "ZaeVpn"

        /** Действие: поднять туннель по профилю из `EXTRA_CONFIG`. */
        const val ACTION_CONNECT = "io.github.yokitoki.zae.tv.CONNECT"

        /** Действие: остановить текущую сессию. */
        const val ACTION_DISCONNECT = "io.github.yokitoki.zae.tv.DISCONNECT"

        const val EXTRA_CONFIG = "config"
        const val EXTRA_USER = "user"
        const val EXTRA_PASS = "pass"
        const val EXTRA_RESPONSE = "response"

        /** Адрес тун-интерфейса и длина префикса. */
        const val EXTRA_ADDRESS = "address"
        const val EXTRA_PREFIX = "prefix"

        /** DNS-сервер туннеля. */
        const val EXTRA_DNS = "dns"

        /** Номер вида события «запрошены учётные данные». */
        const val KIND_AUTH_REQUIRED = "1"
    }
}
