package io.github.yokitoki.zae.tv.ui

import io.github.yokitoki.zae.tv.navigation.TvDestination
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки шапки Android TV.
 *
 * Шапка показывает переходы значками: подписи под знаком на телевизоре
 * не читаются, а место в шапке ограничено. Состав действий вынесен в
 * данные, поэтому проверяется без запуска интерфейса.
 */
class TvHeaderActionsTest {

    @Test
    fun `на корневом экране показаны переходы`() {
        val actions = tvHeaderActions(TvDestination.Root)

        assertEquals(
            listOf(
                TvHeaderAction.CONFIGS,
                TvHeaderAction.PAIRING,
                TvHeaderAction.SETTINGS,
            ),
            actions,
        )
    }

    @Test
    fun `на вложенном экране показан возврат`() {
        val actions = tvHeaderActions(TvDestination.Configs)

        assertEquals(listOf(TvHeaderAction.BACK), actions)
    }

    @Test
    fun `у каждого действия есть значок и описание`() {
        tvHeaderActions(TvDestination.Root).forEach { action ->
            assertTrue(action.icon.commands.isNotBlank(), "У действия ${action.name} нет значка")
            assertTrue(action.label.key.isNotBlank(), "У действия ${action.name} нет описания")
        }
    }

    @Test
    fun `фокус показывается рамкой и увеличением`() {
        // На телевизоре нет курсора: выбранный элемент обязан отличаться
        // от соседей и на расстоянии.
        assertTrue(
            TvFocusDefaults.FocusedBorderWidth > TvFocusDefaults.BorderWidth,
            "Рамка фокуса должна быть толще обычной",
        )
        assertTrue(
            TvFocusDefaults.FocusedScale > 1f,
            "Элемент в фокусе должен увеличиваться",
        )
    }
}
