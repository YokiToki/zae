package io.github.yokitoki.zae.tv.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import io.github.yokitoki.zae.shared.ReconnectDecision
import io.github.yokitoki.zae.shared.ReconnectPolicy
import io.github.yokitoki.zae.tv.R
import io.github.yokitoki.zae.tv.native.SocketProtector
import io.github.yokitoki.zae.tv.native.TunnelFactory
import io.github.yokitoki.zae.tv.native.ZaeNative
import java.io.File
import java.io.IOException

/**
 * Системный VPN-сервис Android.
 *
 * Сервис отвечает за пять вещей:
 *  * создание тун-интерфейса через [VpnService.Builder] по конфигурации,
 *    которую разобрало нативное ядро;
 *  * защиту транспортных сокетов ядра от маршрутизации через сам VPN
 *    (вызов [VpnService.protect]);
 *  * работу в фоне как foreground-сервис: соединение не зависит от
 *    жизненного цикла экрана;
 *  * восстановление соединения при смене сети и ограничение частоты
 *    переподключений;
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

    /** Профиль, по которому поднято текущее соединение. */
    private var currentProfileId: String? = null

    /** Текст профиля текущего соединения: нужен для переподключения. */
    private var currentConfig: String? = null

    /** Учётные данные для переподключения. */
    private var currentUser: String? = null
    private var currentPass: String? = null

    /** Ответ на challenge для переподключения. */
    private var currentResponse: String? = null

    /** Наблюдатель за сетью. */
    private var networkWatcher: NetworkWatcher? = null

    /** Сеть, на которой построен туннель. */
    private var underlyingNetwork: Network? = null

    /** План переподключения: ограничивает частоту попыток. */
    private val reconnectPolicy = ReconnectPolicy()

    /** Планировщик отложенных действий. */
    private val handler = Handler(Looper.getMainLooper())

    /** Запланировано ли переподключение. */
    private var reconnectScheduled = false

    /** Число попыток переподключения, предпринятых ядром подряд. */
    private var reconnectAttempts = 0

    /** Было ли соединение установлено хотя бы раз. */
    private var hasConnected = false

    /** Последнее значение счётчика байтов, доставленных сервером. */
    private var lastReceivedBytes = -1L

    /** Последнее значение счётчика байтов, отправленных серверу. */
    private var lastSentBytes = -1L

    /** Момент последнего ответа от сервера. */
    private var lastReceivedAt = 0L

    /** Момент последней отправки трафика в сервер. */
    private var lastSentAt = 0L

    /** Дескриптор интерфейса-заглушки kill switch. */
    private var killSwitchDescriptor: ParcelFileDescriptor? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        // Пока сервис жив, транспортные сокеты ядра защищаются.
        SocketProtector.install { fd -> protect(fd) }
        // Ядро создаёт интерфейс по разобранной конфигурации: сервис
        // собирает VpnService.Builder из тех же данных.
        TunnelFactory.install { config -> createInterface(config) }
        // Сервис работает в фоне: уведомление постоянно и не зависит от
        // того, открыт ли экран приложения.
        startForegroundNotification(VpnState.Phase.Idle)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification(VpnState.snapshot().phase)
        when (intent?.action) {
            ACTION_CONNECT -> handleConnect(intent)
            ACTION_DISCONNECT -> disconnect()
        }
        // Сервис не перезапускается системой: без активного профиля
        // подключение невозможно, а молчаливое восстановление выглядело бы
        // как unexplained connection.
        return START_NOT_STICKY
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
        val user = intent.getStringExtra(EXTRA_USER)
        val pass = intent.getStringExtra(EXTRA_PASS)
        val response = intent.getStringExtra(EXTRA_RESPONSE)

        val id = try {
            startTunnel("e2e", config, user, pass, response)
        } catch (error: SingleSystemTunnelError) {
            // Второе подключение отклонено: работающий туннель не трогаем.
            Log.w(TAG, "Подключение отклонено: ${error.message}")
            VpnState.update(VpnState.Phase.Failed, error.message)
            return
        }
        if (id == null) {
            Log.e(TAG, "Не удалось запустить сессию")
            return
        }
        Log.i(TAG, "Сессия создана: $id")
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
        // Счётчики новой сессии начинаются с нуля: иначе сторожевой таймер
        // сравнивал бы значения прошлой сессии с текущими.
        lastReceivedBytes = -1L
        lastSentBytes = -1L
        lastReceivedAt = SystemClock.elapsedRealtime()
        lastSentAt = lastReceivedAt

        logThread?.interrupt()
        val thread = Thread {
            var lastState = -1
            while (!Thread.currentThread().isInterrupted) {
                try {
                    val state = ZaeNative.sessionState(sessionId)
                    if (state != lastState) {
                        lastState = state
                        Log.i(TAG, "Состояние: ${stateName(state)}")
                        onSessionStateChanged(state)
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
                        checkTunnelAlive(stats[0], stats[1], lastState == STATE_CONNECTED)
                    }
                    val dropped = ZaeNative.droppedEvents(sessionId)
                    if (dropped > 0) {
                        Log.w(TAG, "Потеряно событий: $dropped")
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
     * Проверяет, что туннель действительно передаёт трафик.
     *
     * Ядро OpenVPN 3 в пользовательском режиме не следит за простоями:
     * директива `ping-restart` из push-опций сервера работает только для
     * DCO. Если сервер пропал, UDP не сообщает об обрыве, и ядро может
     * молча считать соединение живым: трафик уходит в туннель и пропадает
     * там, а переподключение не начинается.
     *
     * Признак умершего туннеля: трафик из устройства продолжает уходить, а
     * ответа нет. Простой туннель без трафика таким признаком не является:
     * в этом случае и исходящего трафика нет.
     *
     * @param bytesIn байты, доставленные сервером в устройство.
     * @param bytesOut байты, отправленные устройством в сервер.
     * @param connected установлено ли соединение.
     */
    private fun checkTunnelAlive(bytesIn: Long, bytesOut: Long, connected: Boolean) {
        val now = SystemClock.elapsedRealtime()

        if (bytesIn != lastReceivedBytes) {
            lastReceivedBytes = bytesIn
            lastReceivedAt = now
        }
        if (bytesOut != lastSentBytes) {
            lastSentBytes = bytesOut
            lastSentAt = now
        }

        if (!connected) {
            return
        }

        val silence = now - lastReceivedAt
        val trafficFlows = now - lastSentAt < SILENCE_WINDOW_MILLIS

        if (trafficFlows && silence > SILENCE_WINDOW_MILLIS) {
            Log.w(TAG, "Ответ от сервера не приходит ${silence} мс при исходящем трафике")
            lastReceivedAt = now
            onConnectionLost("нет ответа от сервера")
        }
    }

    /**
     * Реагирует на изменение состояния сессии.
     *
     * Переход в «соединено» означает, что сеть работает и попытки можно
     * сбросить. Переход в «ошибка» означает, что соединение разорвалось:
     * нужен интерфейс-заглушка и переподключение.
     *
     * @param state код состояния сессии.
     */
    private fun onSessionStateChanged(state: Int) {
        when (state) {
            STATE_CONNECTED -> {
                reconnectPolicy.onSuccess()
                reconnectScheduled = false
                reconnectAttempts = 0
                hasConnected = true
                updateNotification(VpnState.Phase.Connected)
                VpnState.update(VpnState.Phase.Connected)
            }

            STATE_CONNECTING -> {
                // Ядро само повторяет подключение при обрыве транспорта.
                // Пока оно не сдалось, туннель остаётся поднятым, а трафик
                // уходит в него: утечки нет. Но число попыток ограничено:
                // иначе при нестабильной сети ядро будет повторять их
                // бесконечно.
                if (!hasConnected) {
                    return
                }
                reconnectAttempts += 1
                if (reconnectAttempts > reconnectPolicy.maxAttempts) {
                    Log.e(TAG, "Ядро исчерпало попытки переподключения: $reconnectAttempts")
                    onConnectionLost("превышено число попыток переподключения")
                }
            }

            STATE_ERROR -> {
                if (currentConfig != null) {
                    // Соединение разорвалось: закрываем туннель и
                    // переподключаемся с ограничением частоты попыток.
                    onConnectionLost("соединение разорвано")
                }
            }
        }
    }

    /**
     * Обрабатывает потерю соединения.
     *
     * Туннель закрывается, вместо него поднимается интерфейс-заглушка:
     * трафик не должен уходить в открытую сеть, пока VPN не восстановлен.
     * Затем планируется переподключение с ограничением частоты попыток.
     *
     * @param reason причина разрыва.
     */
    private fun onConnectionLost(reason: String) {
        Log.i(TAG, "Соединение потеряно: $reason")
        stopSession()
        establishKillSwitch()
        updateNotification(VpnState.Phase.Reconnecting)
        VpnState.update(VpnState.Phase.Reconnecting, reason)
        scheduleReconnect(reason)
    }

    /**
     * Планирует переподключение с ограничением частоты попыток.
     *
     * @param reason причина, по которой переподключаемся.
     */
    private fun scheduleReconnect(reason: String) {
        if (reconnectScheduled) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        reconnectPolicy.onFailure(now)

        when (val decision = reconnectPolicy.decide(now)) {
            is ReconnectDecision.ConnectNow -> {
                reconnectScheduled = true
                handler.post { performReconnect(reason) }
            }

            is ReconnectDecision.Wait -> {
                reconnectScheduled = true
                Log.i(TAG, "Переподключение через ${decision.delayMillis} мс: $reason")
                handler.postDelayed({ performReconnect(reason) }, decision.delayMillis)
            }

            is ReconnectDecision.GiveUp -> {
                Log.e(TAG, "Попытки переподключения исчерпаны: ${decision.attempts}")
                updateNotification(VpnState.Phase.Failed)
                VpnState.update(
                    VpnState.Phase.Failed,
                    "Не удалось восстановить соединение после ${decision.attempts} попыток",
                )
            }
        }
    }

    /**
     * Выполняет попытку переподключения.
     *
     * @param reason причина переподключения.
     */
    private fun performReconnect(reason: String) {
        reconnectScheduled = false

        val config = currentConfig
        if (config == null) {
            return
        }

        Log.i(TAG, "Переподключение: $reason")

        // Прежняя сессия уже не работает, поэтому её слот освобождается:
        // переподключение — это замена своей сессии, а не второй туннель.
        stopSession()

        val id = try {
            startTunnel(
                currentProfileId ?: "e2e",
                config,
                currentUser,
                currentPass,
                currentResponse,
            )
        } catch (error: SingleSystemTunnelError) {
            // Переподключение отклонено: значит, туннель уже поднят.
            Log.w(TAG, "Переподключение отклонено: ${error.message}")
            scheduleReconnect("системный туннель уже работает")
            return
        }
        if (id == null) {
            scheduleReconnect("не удалось запустить сессию")
        }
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
        val kind = parts.firstOrNull()

        if (kind == KIND_ERROR) {
            // Ошибка ядра: показываем её пользователю и останавливаем
            // соединение, чтобы туннель не остался поднятым впустую.
            val message = parts.getOrNull(4).orEmpty()
            Log.w(TAG, "Ошибка соединения: $message")
            VpnState.update(VpnState.Phase.Failed, message)
            return
        }

        if (kind != KIND_AUTH_REQUIRED) return

        val challenge = parts.getOrNull(3).orEmpty()
        if (challenge.isBlank()) {
            // Сервер снова запросил логин и пароль: значит, предыдущие были
            // отвергнуты. Повторяем те же данные — число неудачных попыток
            // считает ядро, и после предела сессия завершается с понятным
            // сообщением, вместо бесконечного ожидания ввода.
            val user = currentUser
            if (!user.isNullOrBlank()) {
                Log.i(TAG, "Повторный запрос учётных данных: предыдущие отвергнуты")
                ZaeNative.provideCredentials(sessionId, user, currentPass.orEmpty())
            }
            return
        }
        Log.i(TAG, "Запрошены учётные данные: $challenge")

        val response = pendingResponse
        if (!response.isNullOrBlank()) {
            ZaeNative.provideChallengeResponse(sessionId, response)
            pendingResponse = null
            currentResponse = null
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

        // Идентификаторы сессий запоминаются до остановки: stopSession()
        // обнуляет поле сессии сервиса.
        val serviceSession = sessionId
        // Туннель мог быть поднят не сервисом, а драйвером ядра: тогда
        // сессия в сервисе не записана, но остановить её нужно.
        val activeSession = SingleTunnelGuard.shared.activeSessionId

        currentConfig = null
        handler.removeCallbacksAndMessages(null)
        reconnectScheduled = false

        // Причину отзыва фиксируют до остановки сессий: мост отдаёт её
        // драйверу ядра событием ошибки, и общий движок переводит сессию в
        // состояние «ошибка». Если остановить сессию раньше, движок может
        // успеть убрать её и не увидеть причину.
        val reason = getString(R.string.tv_error_vpn_revoked)
        val revokedSession = activeSession ?: serviceSession
        if (revokedSession != null) {
            RevokeBridge.notifyRevoked(revokedSession, reason)
        }

        stopSession()

        if (activeSession != null && activeSession != serviceSession) {
            Log.i(TAG, "Останавливается сессия $activeSession, поднятая драйвером ядра")
            ZaeNative.stopSession(activeSession)
            SingleTunnelGuard.shared.release(activeSession)
        }

        releaseKillSwitch()

        updateNotification(VpnState.Phase.Revoked)
        VpnState.update(VpnState.Phase.Revoked, reason)
        super.onRevoke()
    }

    override fun onDestroy() {
        currentConfig = null
        handler.removeCallbacksAndMessages(null)
        networkWatcher?.stop()
        networkWatcher = null
        stopSession()
        releaseKillSwitch()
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
     * Android разрешает приложению держать один системный туннель, поэтому
     * второе подключение отклоняется: работающий туннель при этом не
     * трогается и продолжает работать.
     *
     * @param profileId идентификатор профиля.
     * @param config текст профиля `.ovpn`.
     * @param user логин для переподключения.
     * @param pass пароль для переподключения.
     * @param response ответ на challenge для переподключения.
     * @return идентификатор созданной сессии либо null, если сессию не удалось
     *   запустить.
     * @throws SingleSystemTunnelError если системный туннель уже работает.
     */
    fun startTunnel(
        profileId: String,
        config: String,
        user: String? = null,
        pass: String? = null,
        response: String? = null,
    ): String? {
        // Проверка единственного туннеля: раньше сервис перед стартом
        // останавливал прежнюю сессию, и второе подключение молча заменяло
        // собой первое. Теперь второе подключение отклоняется.
        SingleTunnelGuard.shared.requireAvailable()

        // Пакет должен быть «подготовлен» системой: без этого establish()
        // возвращает null, даже если разрешение на VPN выдано.
        val consent = VpnService.prepare(this)
        if (consent != null) {
            Log.w(TAG, "Требуется подтверждение разрешения VPN")
            return null
        }

        currentProfileId = profileId
        currentConfig = config
        currentUser = user
        currentPass = pass
        currentResponse = response
        pendingResponse = response

        val id = ZaeNative.createSession(profileId, config, MAX_AUTH_ATTEMPTS)
        sessionId = id
        SingleTunnelGuard.shared.acquire(id)

        if (!user.isNullOrBlank()) {
            ZaeNative.provideCredentials(id, user, pass.orEmpty())
            Log.i(TAG, "Учётные данные переданы")
        }

        updateNotification(VpnState.Phase.Connecting)
        VpnState.update(VpnState.Phase.Connecting)

        startNetworkWatcher()
        startSessionLog(id)
        return id
    }

    /**
     * Включает наблюдение за сетью.
     *
     * Наблюдение нужно, чтобы переподключиться после смены сети: старый
     * маршрут к серверу перестаёт работать.
     */
    private fun startNetworkWatcher() {
        if (networkWatcher != null) {
            return
        }
        val watcher = NetworkWatcher(this) { network ->
            onNetworkChanged(network)
        }
        networkWatcher = watcher
        underlyingNetwork = watcher.currentNetwork()
        watcher.start()
    }

    /**
     * Реагирует на смену сети.
     *
     * Живое соединение не рвётся сразу: транспорт к серверу идёт по старой
     * сети, и ядро само обнаружит обрыв и сообщит об ошибке — тогда
     * сработает обычный путь восстановления. Переподключение планируется
     * только когда соединения уже нет.
     *
     * @param network новая сеть либо null, если сеть потеряна.
     */
    private fun onNetworkChanged(network: Network?) {
        underlyingNetwork = network
        if (currentConfig == null) {
            return
        }
        if (network == null) {
            Log.i(TAG, "Сеть потеряна: переподключение отложено")
            return
        }

        val state = sessionId?.let { ZaeNative.sessionState(it) } ?: STATE_DISCONNECTED
        if (state == STATE_CONNECTED || state == STATE_CONNECTING) {
            Log.i(TAG, "Сеть изменилась во время соединения: ждём реакции ядра")
            return
        }

        Log.i(TAG, "Сеть изменилась: переподключение")
        onConnectionLost("сеть изменилась")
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

            // Трафик приложений, не попавших в туннель, блокируется: без
            // этого при обрыве соединения трафик ушёл бы в открытую сеть
            // в обход VPN.
            builder.setBlocking(true)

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

            // Сеть, на которой построен туннель, указывается системе: иначе
            // она считает туннель единственным маршрутом и обрывает
            // соединение с сервером.
            underlyingNetwork?.let { network ->
                try {
                    builder.setUnderlyingNetworks(arrayOf(network))
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Сеть, на которой построен туннель, не принята: ${e.message}")
                }
            }

            // Дескриптор интерфейса передаётся ядру: detachFd() отдаёт владение
            // дескриптором, поэтому ParcelFileDescriptor закрывается без
            // повторного закрытия того же дескриптора.
            val descriptor = builder.establish() ?: return -1
            val fd = descriptor.detachFd()
            descriptor.close()

            // Настоящий интерфейс заменил заглушку kill switch: заглушка
            // больше не нужна, её дескриптор освобождается.
            releaseKillSwitch()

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
     * Поднимает интерфейс-заглушку kill switch.
     *
     * Пока туннель не работает, трафик должен быть заблокирован, а не уходить
     * в открытую сеть. Интерфейс без адресов туннеля, но с маршрутом по
     * умолчанию и блокировкой трафика закрывает весь исходящий трафик.
     *
     * Дескриптор удерживается сервисом: если его закрыть, интерфейс исчезнет
     * и блокировка прекратится.
     */
    private fun establishKillSwitch() {
        if (killSwitchDescriptor != null) {
            return
        }

        try {
            val builder = Builder()
            builder.setSession("zae-kill-switch")
            builder.setBlocking(true)
            builder.addAddress(KILL_SWITCH_ADDRESS, 32)
            builder.addRoute("0.0.0.0", 0)
            try {
                builder.addAddress(KILL_SWITCH_ADDRESS_V6, 128)
                builder.addRoute("::", 0)
            } catch (e: IllegalArgumentException) {
                // Устройство без IPv6: блокируем только IPv4.
                Log.i(TAG, "IPv6 на устройстве недоступен")
            }
            killSwitchDescriptor = builder.establish()
            Log.i(TAG, "Интерфейс-заглушка поднят: трафик заблокирован")
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Не удалось поднять интерфейс-заглушку", e)
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Система не смогла поднять интерфейс-заглушку", e)
        }
    }

    /** Снимает интерфейс-заглушку kill switch. */
    private fun releaseKillSwitch() {
        val descriptor = killSwitchDescriptor ?: return
        killSwitchDescriptor = null
        try {
            descriptor.close()
        } catch (e: IOException) {
            Log.w(TAG, "Дескриптор интерфейса-заглушки не закрылся: ${e.message}")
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
     * Класс `IpPrefix` появился в Android 13 (API 33), поэтому вызывать
     * метод можно только начиная с этой версии — вызывающий код проверяет
     * версию до обращения.
     *
     * @return префикс либо null, если адрес не числовой.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun numericPrefix(address: String, prefixLength: Int): android.net.IpPrefix? = try {
        android.net.IpPrefix(java.net.InetAddress.getByName(address), prefixLength)
    } catch (e: java.net.UnknownHostException) {
        null
    }

    /** Останавливает активную сессию. */
    fun stopSession() {
        val id = sessionId ?: return
        sessionId = null
        // Поток наблюдения за сессией тоже останавливается: он опрашивает
        // уже удалённую сессию и только мешает.
        logThread?.interrupt()
        logThread = null
        ZaeNative.stopSession(id)
        // Слот единственного системного туннеля освобождается: иначе
        // следующее подключение было бы отклонено как второе.
        SingleTunnelGuard.shared.release(id)
    }

    /**
     * Отключается по команде пользователя.
     *
     * Профиль забывается, чтобы смена сети не вызвала переподключение
     * после того, как пользователь отключился.
     */
    private fun disconnect() {
        currentConfig = null
        handler.removeCallbacksAndMessages(null)
        reconnectScheduled = false
        stopSession()
        releaseKillSwitch()
        updateNotification(VpnState.Phase.Idle)
        VpnState.update(VpnState.Phase.Idle)
    }

    /** Текущая сессия, если она есть. */
    fun currentSession(): String? = sessionId

    private fun startForegroundNotification(phase: VpnState.Phase) {
        val manager = getSystemService(NotificationManager::class.java)
        val notification = buildNotification(phase)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        manager.notify(NOTIFICATION_ID, notification)
    }

    /** Обновляет уведомление: его текст показывает состояние соединения. */
    private fun updateNotification(phase: VpnState.Phase) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(phase))
    }

    private fun buildNotification(phase: VpnState.Phase): Notification {
        val text = when (phase) {
            VpnState.Phase.Idle -> getString(R.string.vpn_notification_text)
            VpnState.Phase.Connecting -> getString(R.string.vpn_notification_connecting)
            VpnState.Phase.Connected -> getString(R.string.vpn_notification_text)
            VpnState.Phase.Reconnecting -> getString(R.string.vpn_notification_reconnecting)
            VpnState.Phase.Failed -> getString(R.string.vpn_notification_failed)
            VpnState.Phase.Revoked -> getString(R.string.vpn_notification_revoked)
        }

        // Пока соединения нет, заглушка блокирует трафик: об этом нужно
        // сказать прямо, иначе пользователь решит, что VPN не работает.
        val blocked = phase == VpnState.Phase.Reconnecting || phase == VpnState.Phase.Failed

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.vpn_notification_title))
            .setContentText(
                if (blocked) getString(R.string.vpn_notification_blocked) else text,
            )
            .setSmallIcon(R.drawable.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.vpn_notification_channel),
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

        /** Номер вида события «ошибка». */
        const val KIND_ERROR = "4"

        /** Код состояния «соединено». */
        private const val STATE_CONNECTED = 2

        /** Код состояния «ошибка». */
        private const val STATE_ERROR = 4

        /** Код состояния «подключение». */
        private const val STATE_CONNECTING = 1

        /** Код состояния «отключено». */
        private const val STATE_DISCONNECTED = 0

        /**
         * Предел числа неудачных попыток ввода пароля.
         *
         * Больше трёх попыток подряд различать «опечатка» от «неверного
         * пароля» нельзя, а ошибочный пароль не должен держать сессию в
         * ожидании ввода бесконечно.
         */
        private const val MAX_AUTH_ATTEMPTS = 3

        /**
         * Окно тишины, за пределами которого туннель считается умершим.
         *
         * За столько секунд ответ от сервера приходит при любом живом
         * соединении: задержка в одну-две секунды — обычное дело.
         */
        private const val SILENCE_WINDOW_MILLIS = 45_000L

        /** Адрес интерфейса-заглушки kill switch. */
        private const val KILL_SWITCH_ADDRESS = "10.255.255.1"

        /** Адрес интерфейса-заглушки kill switch для IPv6. */
        private const val KILL_SWITCH_ADDRESS_V6 = "fd00:1::1"
    }
}
