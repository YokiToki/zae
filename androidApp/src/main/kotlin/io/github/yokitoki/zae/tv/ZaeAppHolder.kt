package io.github.yokitoki.zae.tv

import io.github.yokitoki.zae.shared.app.ZaeAppContainer

/**
 * Доступ к сборке общего кода приложения из фоновых компонентов.
 *
 * Экран создаёт контейнер, а отладочные проверки (broadcast-приёмник в
 * debug-сборке) должны им пользоваться, не создавая второй контейнер: два
 * контейнера означали бы два набора состояния и два подключения.
 */
object ZaeAppHolder {

    /** Контейнер приложения либо null, если экран ещё не создан. */
    @Volatile
    var container: ZaeAppContainer? = null
        private set

    /**
     * Сохраняет контейнер приложения.
     *
     * @param container сборка общего кода.
     */
    fun set(container: ZaeAppContainer) {
        this.container = container
    }
}
