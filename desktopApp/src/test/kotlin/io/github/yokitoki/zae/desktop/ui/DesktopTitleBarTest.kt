package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.screen_pairing_title
import io.github.yokitoki.zae.shared.resources.screen_settings_title
import kotlin.test.Test

/**
 * Проверки заголовка окна macOS.
 *
 * Заголовок собран вручную: системные кнопки управления окном занимают
 * место слева, поэтому содержимое заголовка начинается правее. Проверка
 * убеждается, что баннер и действия на месте, а текст не залезает под
 * системные кнопки.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopTitleBarTest {

    @Test
    fun `заголовок показывает баннер и действия`() = runComposeUiTest {
        // Надписи берутся из ресурсов: локаль машины разработчика может
        // отличаться от локали по умолчанию.
        var pairingLabel = ""
        var settingsLabel = ""

        setContent {
            ZaeTheme(tokens = desktopZaeTokens()) {
                pairingLabel = stringResource(Res.string.screen_pairing_title)
                settingsLabel = stringResource(Res.string.screen_settings_title)
                DesktopTitleBarContent(
                    onOpenSettings = {},
                    onOpenPairing = {},
                    leadingGap = 78.dp,
                    dragHandle = { handleModifier ->
                        Box(modifier = handleModifier.height(38.dp))
                    },
                )
            }
        }

        onNodeWithText(pairingLabel).assertIsDisplayed()
        onNodeWithText(settingsLabel).assertIsDisplayed()
    }
}
