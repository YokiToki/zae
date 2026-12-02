package io.github.yokitoki.zae.tv.ui

import android.os.Build
import io.github.yokitoki.zae.shared.discovery.DeviceDiscovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Управление обнаружением соседних устройств на экране сопряжения.
 *
 * Обнаружение живёт ровно столько, сколько открыт экран: при уходе с
 * экрана подписка mDNS снимается, а служба отзывается. Оставленная
 * подписка продолжает держать сетевой трафик и разряжает батарею, поэтому
 * остановка — обязательная часть жизненного цикла экрана, а не
 * оптимизация.
 *
 * @param discovery обнаружение устройств.
 * @param scope область корутин приложения.
 * @param displayName имя устройства, видное соседям по сети.
 */
class TvPairingController(
    private val discovery: DeviceDiscovery,
    private val scope: CoroutineScope,
    private val displayName: String,
) {

    /**
     * Публикует службу и начинает поиск соседних устройств.
     *
     * Публикация идёт первой: сосед должен увидеть устройство, даже если
     * поиск ещё не начат.
     */
    fun start() {
        scope.launch {
            runCatching { discovery.publish(displayName) }
            runCatching { discovery.startDiscovery() }
        }
    }

    /**
     * Останавливает поиск и снимает публикацию.
     */
    fun stop() {
        discovery.stopDiscovery()
        scope.launch {
            runCatching { discovery.unpublish() }
        }
    }
}

/**
 * Имя устройства, публикуемое в сети.
 *
 * Через mDNS видно только имя: никаких адресов, профилей и идентификаторов
 * сессий там быть не должно.
 *
 * @return имя устройства либо `ZAE`, если модель неизвестна.
 */
internal fun androidDeviceDisplayName(): String =
    Build.MODEL.trim().ifEmpty { "ZAE" }
