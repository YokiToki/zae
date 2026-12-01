package io.github.yokitoki.zae.tv.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.yokitoki.zae.tv.native.SocketProtector
import io.github.yokitoki.zae.tv.native.TunnelFactory
import io.github.yokitoki.zae.tv.native.ZaeNative
import java.io.File
import java.io.IOException

/**
 * Системный VPN-сервис Android.
 *
 * Сервис отвечает за три вещи:
 *  * создание тун-интерфейса через [VpnService.Builder] по конфигурации,
 *    которую разобрало нативное ядро;
 *  * защиту транспортных сокетов ядра от маршрутизации через сам VPN
 *    (вызов [VpnService.protect]);
 *  * корректное завершение сессии при отзыве разрешения VPN
 *    ([onRevoke]) или уничтожении сервиса.
 *
 * Порядок работы задан ядром: сервер присылает push-опции, ядро их разбирает
 * и только после этого просит создать интерфейс. Поэтому сервис не знает
 * адресов, маршрутов и DNS заранее — они приходят в момент создания
 * интерфейса, уже разобранными ядром.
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
        // Ядро создаёт интерфейс по разобранной конфигурации: сервис
        // собирает VpnService.Builder из тех же данных.
        TunnelFactory.install { config -> createInterface(config) }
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

        // Адреса, маршруты и DNS придёт ядро: сервер присылает push-опции,
        // ядро их разбирает и передаёт готовую конфигурацию сюда.
        val id = startTunnel("e2e", config)
        if (id == null) {
            Log.e(TAG, "Не удалось запустить сессию")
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
                    if (stats.size >= 5) {
                        Log.i(
                            TAG,
                            "Счётчики: в=${stats[0]} out=${stats[1]} " +
                                "пакетов=${stats[2]}/${stats[3]} время=${stats[4]}с"
                        )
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
        TunnelFactory.remove()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /**
     * Поднимает туннель по профилю.
     *
     * Тун-интерфейс создаёт ядро: после разбора push-опций оно обращается к
     * сервису через [TunnelFactory] и получает готовый дескриптор.
     *
     * @param profileId идентификатор профиля.
     * @param config текст профиля `.ovpn`.
     * @return идентификатор созданной сессии либо null, если сессию не удалось
     *   запустить.
     */
    fun startTunnel(profileId: String, config: String): String? {
        stopSession()

        // Пакет должен быть «подготовлен» системой: без этого establish()
        // возвращает null, даже если разрешение на VPN выдано.
        val consent = VpnService.prepare(this)
        if (consent != null) {
            Log.w(TAG, "Требуется подтверждение разрешения VPN")
            return null
        }

        val id = ZaeNative.createSession(profileId, config)
        sessionId = id
        return id
    }

    /**
     * Создаёт тун-интерфейс по конфигурации, разобранной ядром.
     *
     * Вызывается из потока ядра: конфигурация приходит в JSON, собранном
     * нативным слоем из push-опций сервера.
     *
     * @param config конфигурация туннеля в JSON.
     * @return дескриптор интерфейса или -1, если создать интерфейс не удалось.
     */
    private fun createInterface(config: String): Int {
        val parsed = try {
            TunnelConfiguration.parse(config)
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Конфигурация туннеля не разобрана", e)
            return -1
        }

        Log.i(TAG, "Конфигурация туннеля от ядра: ${parsed.describe()}")

        if (parsed.addresses.isEmpty()) {
            Log.e(TAG, "Ядро не прислало адрес тун-интерфейса")
            return -1
        }

        return try {
            val builder = Builder()
            builder.setSession(if (parsed.sessionName.isNotEmpty()) parsed.sessionName else "zae")
            if (parsed.mtu > 0) {
                builder.setMtu(parsed.mtu)
            }

            for (address in parsed.addresses) {
                if (isFamilyBlocked(parsed, address.ipv6)) continue
                builder.addAddress(address.address, address.prefixLength)
            }

            // Маршруты: ядро уже отделило маршруты туннеля от исключаемых.
            for (route in parsed.routes) {
                if (isFamilyBlocked(parsed, route.ipv6)) continue
                builder.addRoute(route.address, route.prefixLength)
            }

            // Исключение маршрутов появилось в Android только в API 33: на более
            // старых системах исключить маршрут нечем, поэтому локальная сеть
            // на них остаётся в туннеле.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                for (route in parsed.excludedRoutes) {
                    val prefix = numericPrefix(route.address, route.prefixLength)
                    if (prefix == null) {
                        Log.w(TAG, "Исключаемый маршрут не разобран: ${route.address}/${route.prefixLength}")
                        continue
                    }
                    builder.excludeRoute(prefix)
                }
            } else if (parsed.excludedRoutes.isNotEmpty()) {
                Log.w(TAG, "Исключение локальной сети доступно только с Android 13")
            }

            for (dns in parsed.dnsServers) {
                if (isFamilyBlocked(parsed, dns.ipv6)) continue
                builder.addDnsServer(dns.address)
            }
            for (domain in parsed.searchDomains) {
                builder.addSearchDomain(domain)
            }

            // Дескриптор интерфейса передаётся ядру: detachFd() отдаёт владение
            // дескриптором, поэтому ParcelFileDescriptor закрывается без
            // повторного закрытия того же дескриптора.
            val descriptor = builder.establish() ?: return -1
            val fd = descriptor.detachFd()
            descriptor.close()
            fd
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Система отвергла конфигурацию туннеля", e)
            -1
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Система не смогла создать тун-интерфейс", e)
            -1
        }
    }

    /**
     * Проверяет, запрещено ли ядром семейство адресов.
     *
     * Ядро запрещает семейство, когда сервер прислал `block-ipv4` или
     * `block-ipv6`. Запрещённое семейство в интерфейс не добавляется: в
     * Android трафик семейства, для которого не задано ни адреса, ни
     * маршрута, ни DNS-сервера, блокируется системой и наружу не уходит.
     *
     * @param parsed конфигурация туннеля.
     * @param ipv6 true, если элемент относится к IPv6.
     * @return true, если семейство запрещено.
     */
    private fun isFamilyBlocked(parsed: TunnelConfiguration, ipv6: Boolean): Boolean {
        val blocked = if (ipv6) parsed.blockIPv6 else parsed.blockIPv4
        if (blocked) {
            Log.i(TAG, "Семейство ${if (ipv6) "IPv6" else "IPv4"} заблокировано ядром")
        }
        return blocked
    }

    /**
     * Собирает префикс маршрута из числового адреса.
     *
     * Имя хоста не принимается: адреса маршрутов всегда числовые, а разбор
     * имени потребовал бы обращения к DNS.
     *
     * @return префикс либо null, если адрес не числовой.
     */
    private fun numericPrefix(address: String, prefixLength: Int): android.net.IpPrefix? = try {
        android.net.IpPrefix(java.net.InetAddress.getByName(address), prefixLength)
    } catch (e: java.net.UnknownHostException) {
        null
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

        /** Номер вида события «запрошены учётные данные». */
        const val KIND_AUTH_REQUIRED = "1"
    }
}
