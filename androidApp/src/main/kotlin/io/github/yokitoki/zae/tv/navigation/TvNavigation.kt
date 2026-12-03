package io.github.yokitoki.zae.tv.navigation

import io.github.yokitoki.zae.shared.domain.ProfileId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Экран приложения на Android TV.
 *
 * Свой стек экранов вместо внешней библиотеки навигации: приложению нужно
 * всего несколько экранов и одно правило — «Назад» на вложенном экране
 * возвращает на корневой, а на корневом закрывает приложение. Своё решение
 * даёт предсказуемое поведение аппаратной кнопки и не тянет в проект лишних
 * зависимостей.
 */
sealed interface TvDestination {

    /**
     * Корневой экран: состояние соединения и кнопка подключения.
     */
    data object Root : TvDestination

    /**
     * Список конфигураций.
     */
    data object Configs : TvDestination

    /**
     * Настройки приложения.
     */
    data object Settings : TvDestination

    /**
     * Вложенный экран: сведения о профиле и диагностика туннеля.
     *
     * @property profileId профиль, который открыт.
     */
    data class ProfileDetails(val profileId: ProfileId) : TvDestination

    /**
     * Экран сопряжения устройств.
     *
     * Сопряжение — отдельная задача, а не часть управления туннелем:
     * поэтому у него собственный экран, а не раздел главного.
     */
    data object Pairing : TvDestination
}

/**
 * Стек экранов приложения.
 *
 * Стек хранится в потоке состояния: экран перерисовывается при каждом
 * переходе, а кнопка «Назад» читает текущий стек и решает, возвращаться
 * назад или закрывать приложение.
 */
class TvNavigationStack {

    private val _stack = MutableStateFlow<List<TvDestination>>(listOf(TvDestination.Root))

    /** Текущий стек экранов: последний элемент — видимый экран. */
    val stack: StateFlow<List<TvDestination>> = _stack.asStateFlow()

    /** Видимый экран. */
    val current: TvDestination get() = _stack.value.last()

    /** Есть ли куда возвращаться по кнопке «Назад». */
    val canGoBack: Boolean get() = _stack.value.size > 1

    /**
     * Открывает экран поверх текущего.
     *
     * @param destination экран, который нужно показать.
     */
    fun push(destination: TvDestination) {
        _stack.value = _stack.value + destination
    }

    /**
     * Возвращает на предыдущий экран.
     *
     * @return true, если экран снят; false, если стек уже пуст и закрывать
     *   должен сам экран.
     */
    fun pop(): Boolean {
        val currentStack = _stack.value
        if (currentStack.size <= 1) {
            return false
        }
        _stack.value = currentStack.dropLast(1)
        return true
    }

    /** Возвращает на корневой экран. */
    fun popToRoot() {
        _stack.value = listOf(TvDestination.Root)
    }
}
