package io.github.yokitoki.zae.shared.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Бюджет анимаций интерфейса.
 *
 * Бюджет отвечает за то, сколько непрерывной анимации приложение готово
 * тратить. На слабых устройствах Android TV и в режиме экономии энергии
 * непрерывные эффекты (пульсация, «дыхание» градиента) отключаются, чтобы
 * интерфейс не съедал батарею и не перегружал слабое железо.
 *
 * Одноразовые эффекты, несущие смысл (вращающийся дуг подключения и shake
 * при ошибке), сохраняются: без них пользователь не поймёт, что происходит.
 *
 * @property reducedMotion признак того, что непрерывные эффекты ограничены.
 */
@Immutable
data class AnimationBudget(
    val reducedMotion: Boolean = false,
) {
    /**
     * Разрешены ли непрерывные эффекты: пульсация и градиентное «дыхание».
     */
    val continuousEffectsAllowed: Boolean get() = !reducedMotion
}

/**
 * Бюджет по умолчанию: без ограничений.
 */
val DefaultAnimationBudget = AnimationBudget()

/**
 * Текущий бюджет анимаций.
 *
 * Платформы подставляют своё значение: Android TV — режим экономии
 * энергии из `PowerManager`, macOS — пользовательская настройка.
 */
val LocalAnimationBudget = staticCompositionLocalOf { DefaultAnimationBudget }

/**
 * Бюджет анимаций текущей композиции.
 */
@Composable
fun animationBudget(): AnimationBudget = LocalAnimationBudget.current
