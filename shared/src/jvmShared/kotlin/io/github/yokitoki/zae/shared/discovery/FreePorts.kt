package io.github.yokitoki.zae.shared.discovery

import java.net.ServerSocket

/**
 * Подбор свободного TCP-порта для публикации службы.
 *
 * Порт служебный: он нужен только для того, чтобы mDNS-служба была
 * корректной. Реальные данные ZAE передаются по своему защищённому
 * каналу.
 */
object FreePorts {

    /**
     * Возвращает порт, который сейчас свободен на машине.
     */
    fun findFreePort(): Int = ServerSocket(0).use { socket -> socket.localPort }
}
