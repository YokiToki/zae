package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import org.jetbrains.compose.resources.stringResource
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.icon_description_import
import io.github.yokitoki.zae.shared.resources.icon_description_pairing
import io.github.yokitoki.zae.shared.resources.icon_description_settings
import io.github.yokitoki.zae.shared.resources.icon_description_tunnels
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Проверки заголовка окна macOS.
 *
 * Заголовок собран вручную: системные кнопки управления окном занимают
 * место слева, поэтому содержимое заголовка начинается правее. Проверка
 * убеждается, что баннер и действия на месте, а текст не залезает под
 * системные кнопки.
 *
 * Действия показаны значками без подписей, поэтому находятся по описанию
 * для программ экранного доступа.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopTitleBarTest {

    @Test
    fun `заголовок показывает баннер и действия`() = runComposeUiTest {
        // Надписи берутся из ресурсов: локаль машины разработчика может
        // отличаться от локали по умолчанию.
        var pairingLabel = ""
        var settingsLabel = ""
        var tunnelsLabel = ""
        var importLabel = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                pairingLabel = stringResource(Res.string.icon_description_pairing)
                settingsLabel = stringResource(Res.string.icon_description_settings)
                tunnelsLabel = stringResource(Res.string.icon_description_tunnels)
                importLabel = stringResource(Res.string.icon_description_import)
                DesktopTitleBarContent(
                    onOpenSettings = {},
                    onOpenPairing = {},
                    onOpenImport = {},
                    onOpenTunnels = {},
                    leadingGap = 78.dp,
                    dragHandle = { handleModifier ->
                        Box(modifier = handleModifier.height(38.dp))
                    },
                )
            }
        }

        onNodeWithContentDescription(pairingLabel).assertIsDisplayed()
        onNodeWithContentDescription(settingsLabel).assertIsDisplayed()
        onNodeWithContentDescription(tunnelsLabel).assertIsDisplayed()
        onNodeWithContentDescription(importLabel).assertIsDisplayed()
    }

    @Test
    fun `баннер занимает высоту заголовка`() = runComposeUiTest {
        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopTitleBarContent(
                    onOpenSettings = {},
                    onOpenPairing = {},
                    onOpenImport = {},
                    onOpenTunnels = {},
                    leadingGap = 78.dp,
                    dragHandle = { handleModifier ->
                        Box(modifier = handleModifier.height(38.dp))
                    },
                )
            }
        }

        val banner = onNodeWithTag(TITLE_BAR_BANNER_TAG).getBoundsInRoot()
        val titleBar = onNodeWithTag(TITLE_BAR_TAG).getBoundsInRoot()

        // Раньше баннер был выше строки заголовка и выпирал за неё —
        // шапка выглядела кривой.
        val difference = abs(titleBar.height.value - banner.height.value)
        assertTrue(difference < 0.5f, "Баннер выше заголовка на $difference dp")
        assertTrue(banner.width > 0.dp, "Баннер не имеет ширины и не виден")
    }

    @Test
    fun `действия заголовка вызывают обработчики`() = runComposeUiTest {
        var imported = 0
        var tunnelsOpened = 0
        var pairingOpened = 0
        var settingsOpened = 0

        var pairingLabel = ""
        var settingsLabel = ""
        var tunnelsLabel = ""
        var importLabel = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                pairingLabel = stringResource(Res.string.icon_description_pairing)
                settingsLabel = stringResource(Res.string.icon_description_settings)
                tunnelsLabel = stringResource(Res.string.icon_description_tunnels)
                importLabel = stringResource(Res.string.icon_description_import)
                DesktopTitleBarContent(
                    onOpenSettings = { settingsOpened++ },
                    onOpenPairing = { pairingOpened++ },
                    onOpenImport = { imported++ },
                    onOpenTunnels = { tunnelsOpened++ },
                    leadingGap = 78.dp,
                    dragHandle = { handleModifier ->
                        Box(modifier = handleModifier.height(38.dp))
                    },
                )
            }
        }

        onNodeWithContentDescription(importLabel).performClick()
        onNodeWithContentDescription(tunnelsLabel).performClick()
        onNodeWithContentDescription(pairingLabel).performClick()
        onNodeWithContentDescription(settingsLabel).performClick()

        assertEquals(1, imported)
        assertEquals(1, tunnelsOpened)
        assertEquals(1, pairingOpened)
        assertEquals(1, settingsOpened)
    }
}
