package io.github.yokitoki.zae.tv.vpn

import java.util.concurrent.ConcurrentHashMap

/**
 * Мост между отзывом разрешения VPN и общим состоянием сессии.
 *
 * Отзыв разрешения приходит системой в [ZaeVpnService.onRevoke]: сервис
 * закрывает туннель, но общее состояние сессии живёт в общем коде, а
 * сервис о нём не знает. Мост передаёт причину отзыва в драйвер ядра:
 * драйвер отдаёт её событием ошибки, а общий движок переводит сессию в
 * состояние «ошибка» с понятной причиной.
 *
 * Переход состояния выполняется в общем коде, поэтому правки `:shared` не
 * требуются.
 */
object RevokeBridge {

    /** Причины отзыва по сессиям. */
    private val reasons = ConcurrentHashMap<String, String>()

    /**
     * Сообщает, что разрешение VPN отозвано.
     *
     * @param sessionId сессия, туннель которой остановлен.
     * @param reason причина, которую увидит пользователь.
     */
    fun notifyRevoked(sessionId: String?, reason: String) {
        if (sessionId.isNullOrBlank()) {
            return
        }
        reasons[sessionId] = reason
    }

    /**
     * Забирает причину отзыва для сессии.
     *
     * Причина выдаётся один раз: сессия переходит в состояние ошибки один
     * раз, а повторные события с той же причиной только мешали бы.
     *
     * @param sessionId сессия туннеля.
     * @return причина отзыва либо null, если отзыва не было.
     */
    fun takeFailure(sessionId: String): String? = reasons.remove(sessionId)

    /** Сбрасывает накопленные причины. */
    fun clear() {
        reasons.clear()
    }
}
