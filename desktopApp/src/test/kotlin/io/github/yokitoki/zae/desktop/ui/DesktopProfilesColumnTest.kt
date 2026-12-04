package io.github.yokitoki.zae.desktop.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import io.github.yokitoki.zae.shared.design.ZaeTheme
import io.github.yokitoki.zae.shared.design.desktopZaeTokens
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.import_profile_drop_hint
import org.jetbrains.compose.resources.stringResource
import kotlin.test.Test

/**
 * Проверки списка профилей окна macOS.
 *
 * Когда профилей нет, пользователь должен видеть, что конфигурацию можно
 * перетащить в окно: на macOS это самый быстрый путь импорта.
 */
@OptIn(ExperimentalTestApi::class)
class DesktopProfilesColumnTest {

    @Test
    fun `пустой список подсказывает перетаскивание файла`() = runComposeUiTest {
        lateinit var dropHint: String
        setContent {
            dropHint = stringResource(Res.string.import_profile_drop_hint)
            ZaeTheme(tokens = desktopZaeTokens()) {
                DesktopProfilesColumn(
                    profiles = emptyList(),
                    sessions = emptyList(),
                    selectedProfileId = null,
                    onSelectProfile = {},
                    onConnect = {},
                    onDelete = {},
                    onIpv6AllowedChange = { _, _ -> },
                    onRefresh = {},
                )
            }
        }

        onNodeWithText(dropHint).assertIsDisplayed()
    }
}
