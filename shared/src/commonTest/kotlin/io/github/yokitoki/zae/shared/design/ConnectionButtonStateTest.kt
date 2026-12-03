package io.github.yokitoki.zae.shared.design

import io.github.yokitoki.zae.shared.design.components.ConnectButtonAnimation
import io.github.yokitoki.zae.shared.design.components.OrbitAnimation
import io.github.yokitoki.zae.shared.design.components.OrbitPhase
import io.github.yokitoki.zae.shared.design.components.animation
import io.github.yokitoki.zae.shared.design.components.ConnectButtonDescription
import io.github.yokitoki.zae.shared.design.components.ConnectButtonVisualState
import io.github.yokitoki.zae.shared.design.components.connectButtonAnimation
import io.github.yokitoki.zae.shared.design.components.connectButtonDisconnects
import io.github.yokitoki.zae.shared.design.components.toConnectButtonDescription
import io.github.yokitoki.zae.shared.design.components.toConnectButtonVisualState
import io.github.yokitoki.zae.shared.domain.TunnelState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверка соответствия состояния туннеля и вида круглой кнопки.
 */
class ConnectionButtonStateTest {

    @Test
    fun idleСоответствуетСостояниюПокоя() {
        assertEquals(
            ConnectButtonVisualState.IDLE,
            TunnelState.IDLE.toConnectButtonVisualState(),
        )
    }

    @Test
    fun connectingСоответствуетСостояниюПодключения() {
        assertEquals(
            ConnectButtonVisualState.CONNECTING,
            TunnelState.CONNECTING.toConnectButtonVisualState(),
        )
    }

    @Test
    fun connectedСоответствуетСостояниюАктивногоТуннеля() {
        assertEquals(
            ConnectButtonVisualState.CONNECTED,
            TunnelState.CONNECTED.toConnectButtonVisualState(),
        )
    }

    @Test
    fun errorСоответствуетСостояниюОшибки() {
        assertEquals(
            ConnectButtonVisualState.ERROR,
            TunnelState.ERROR.toConnectButtonVisualState(),
        )
    }

    @Test
    fun промежуточныеСостоянияСводятсяКПодключению() {
        assertEquals(
            ConnectButtonVisualState.CONNECTING,
            TunnelState.AUTHENTICATING.toConnectButtonVisualState(),
        )
        assertEquals(
            ConnectButtonVisualState.CONNECTING,
            TunnelState.DISCONNECTING.toConnectButtonVisualState(),
        )
    }

    @Test
    fun вСостоянииПокояКнопкаПодключает() {
        assertFalse(connectButtonDisconnects(TunnelState.IDLE))
    }

    @Test
    fun вСостоянииПодключенияКнопкаОтменяет() {
        assertTrue(connectButtonDisconnects(TunnelState.CONNECTING))
        assertTrue(connectButtonDisconnects(TunnelState.AUTHENTICATING))
    }

    @Test
    fun вАктивномСостоянииКнопкаОтключает() {
        assertTrue(connectButtonDisconnects(TunnelState.CONNECTED))
        assertTrue(connectButtonDisconnects(TunnelState.DISCONNECTING))
    }

    @Test
    fun приОшибкеКнопкаПредлагаетПодключитьсяСнова() {
        assertFalse(connectButtonDisconnects(TunnelState.ERROR))
    }

    @Test
    fun описаниеКнопкиРазличаетВсеСостояния() {
        val descriptions = TunnelState.entries.map { it.toConnectButtonDescription() }
        assertEquals(descriptions.size, descriptions.toSet().size)
    }
}

/**
 * Проверка того, что анимация выводится из состояния туннеля.
 */
class ConnectionButtonAnimationTest {

    @Test
    fun вПокоеКнопкаПульсирует() {
        assertEquals(
            ConnectButtonAnimation.PULSE,
            connectButtonAnimation(TunnelState.IDLE, reducedMotion = false),
        )
    }

    @Test
    fun приПодключенииКнопкаПоказываетВращающийсяДуг() {
        assertEquals(
            ConnectButtonAnimation.SPINNING_ARC,
            connectButtonAnimation(TunnelState.CONNECTING, reducedMotion = false),
        )
    }

    @Test
    fun вАктивномСостоянииКнопкаДышит() {
        assertEquals(
            ConnectButtonAnimation.BREATHE,
            connectButtonAnimation(TunnelState.CONNECTED, reducedMotion = false),
        )
    }

    @Test
    fun приОшибкеКнопкаПокачивается() {
        assertEquals(
            ConnectButtonAnimation.SHAKE,
            connectButtonAnimation(TunnelState.ERROR, reducedMotion = false),
        )
    }

    @Test
    fun анимацияОстанавливаетсяПриСменеСостояния() {
        // Для каждого состояния анимация своя: одна анимация не может
        // «пережить» переход в другое состояние.
        val byState = TunnelState.entries.associateWith { connectButtonAnimation(it, reducedMotion = false) }
        assertEquals(
            ConnectButtonAnimation.PULSE,
            byState.getValue(TunnelState.IDLE),
        )
        assertEquals(
            ConnectButtonAnimation.SPINNING_ARC,
            byState.getValue(TunnelState.CONNECTING),
        )
        assertEquals(
            ConnectButtonAnimation.BREATHE,
            byState.getValue(TunnelState.CONNECTED),
        )
        assertEquals(
            ConnectButtonAnimation.SHAKE,
            byState.getValue(TunnelState.ERROR),
        )
    }

    @Test
    fun анимацияНеНакладываетсяДругНаДруга() {
        val animations = TunnelState.entries.map { connectButtonAnimation(it, reducedMotion = false) }
        // AUTHENTICATING и DISCONNECTING используют тот же дуг, что и
        // CONNECTING, остальные состояния — свои.
        assertEquals(
            animations.count { it == ConnectButtonAnimation.SPINNING_ARC },
            3,
        )
    }
}

/**
 * Проверка ограничения стоимости анимаций.
 */
class AnimationBudgetTest {

    @Test
    fun обычныйБюджетРазрешаетНепрерывныеЭффекты() {
        assertTrue(AnimationBudget().continuousEffectsAllowed)
        assertFalse(AnimationBudget().reducedMotion)
    }

    @Test
    fun режимЭкономииОтключаетПульсацию() {
        assertEquals(
            ConnectButtonAnimation.NONE,
            connectButtonAnimation(TunnelState.IDLE, reducedMotion = true),
        )
    }

    @Test
    fun режимЭкономииОграничиваетДыханиеАктивногоТуннеля() {
        assertEquals(
            ConnectButtonAnimation.NONE,
            connectButtonAnimation(TunnelState.CONNECTED, reducedMotion = true),
        )
    }

    @Test
    fun режимЭкономииСохраняетИнформативныеЭффекты() {
        assertEquals(
            ConnectButtonAnimation.SPINNING_ARC,
            connectButtonAnimation(TunnelState.CONNECTING, reducedMotion = true),
        )
        assertEquals(
            ConnectButtonAnimation.SHAKE,
            connectButtonAnimation(TunnelState.ERROR, reducedMotion = true),
        )
    }

    @Test
    fun бюджетПоУмолчаниюНеОграничиваетАнимации() {
        assertTrue(animationBudgetForTest().continuousEffectsAllowed)
    }

    @Test
    fun ограниченныйБюджетСнимаетНепрерывныеЭффекты() {
        assertFalse(AnimationBudget(reducedMotion = true).continuousEffectsAllowed)
    }

    @Test
    fun режимЭкономииОстанавливаетВращениеДугиОрбиты() {
        assertEquals(
            OrbitAnimation.STATIC,
            OrbitPhase.CONNECTING.animation(reducedMotion = true),
        )
    }

    @Test
    fun режимЭкономииОстанавливаетСпутникОрбиты() {
        assertEquals(
            OrbitAnimation.STATIC,
            OrbitPhase.CONNECTED.animation(reducedMotion = true),
        )
    }

    @Test
    fun обычныйБюджетВращаетДугуИДвигаетСпутник() {
        assertEquals(
            OrbitAnimation.SWEEP,
            OrbitPhase.CONNECTING.animation(reducedMotion = false),
        )
        assertEquals(
            OrbitAnimation.SATELLITE,
            OrbitPhase.CONNECTED.animation(reducedMotion = false),
        )
    }

    @Test
    fun состояниеОшибкиОстаётсяНеподвижным() {
        assertEquals(
            OrbitAnimation.STATIC,
            OrbitPhase.ERROR.animation(reducedMotion = false),
        )
        assertEquals(
            OrbitAnimation.STATIC,
            OrbitPhase.IDLE.animation(reducedMotion = false),
        )
    }

    private fun animationBudgetForTest(): AnimationBudget = DefaultAnimationBudget
}

/**
 * Проверка доступности круглой кнопки.
 */
class ConnectionButtonAccessibilityTest {

    @Test
    fun каждоеСостояниеИмеетСвоёОписание() {
        val descriptions = TunnelState.entries.map { it.toConnectButtonDescription() }
        assertEquals(
            descriptions.size,
            descriptions.toSet().size,
        )
    }

    @Test
    fun описаниеПокояГоворитОПодключении() {
        assertEquals(ConnectButtonDescription.IDLE, TunnelState.IDLE.toConnectButtonDescription())
    }

    @Test
    fun описаниеПодключенияГоворитОбОтмене() {
        assertEquals(
            ConnectButtonDescription.CONNECTING,
            TunnelState.CONNECTING.toConnectButtonDescription(),
        )
    }

    @Test
    fun описаниеАктивногоТуннеляГоворитОбОтключении() {
        assertEquals(
            ConnectButtonDescription.CONNECTED,
            TunnelState.CONNECTED.toConnectButtonDescription(),
        )
    }

    @Test
    fun описаниеОшибкиОтдельное() {
        assertEquals(ConnectButtonDescription.ERROR, TunnelState.ERROR.toConnectButtonDescription())
    }
}
