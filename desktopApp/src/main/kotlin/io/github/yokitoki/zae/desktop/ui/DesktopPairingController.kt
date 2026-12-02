package io.github.yokitoki.zae.desktop.ui

import io.github.yokitoki.zae.shared.discovery.DeviceDiscovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Управление обнаружением соседних устройств на экране сопряжения.
 *
 * Обнаружение живёт ровно столько, сколько открыт экран: при уходе с
 * экрана подписка mDNS снимается, а служба отзывается. Оставленная
 * подписка продолжает держать сетевой трафик, поэтому остановка —
 * обязательная часть жизненного цикла экрана.
 *
 * @param discovery обнаружение устройств.
 * @param scope область корутин приложения.
 * @param displayName имя устройства, видное соседям по сети.
 */
class DesktopPairingController(
    private val discovery: DeviceDiscovery,
    private val scope: CoroutineScope,
    private val displayName: String,
) {

    /**
     * Публикует службу и начинает поиск соседних устройств.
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
 * @return имя устройства либо `ZAE`, если имя хоста неизвестно.
 */
internal fun desktopDeviceDisplayName(): String =
    sequenceOf(System.getenv("HOSTNAME"), System.getenv("COMPUTERNAME"))
        .mapNotNull { it?.trim() }
        .firstOrNull { it.isNotEmpty() }
        ?: "ZAE"
