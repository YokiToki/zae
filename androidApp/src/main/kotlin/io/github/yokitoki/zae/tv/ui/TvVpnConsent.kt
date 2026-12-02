package io.github.yokitoki.zae.tv.ui

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.tv.R

/**
 * Запрос разрешения VPN перед подключением.
 *
 * Разрешение выдаёт система: без него туннель поднять нельзя, а окно
 * подтверждения показывает сама система. Поэтому сначала проверяется
 * наличие согласия, и только потом запускается подключение: иначе
 * пользователь увидел бы ошибку вместо понятного запроса.
 *
 * @param controller действия подключения.
 * @return функция, начинающая подключение профиля.
 */
@Composable
internal fun rememberConsentRequest(
    controller: TvConnectionController,
): (Profile) -> Unit {
    val context = LocalContext.current
    var pendingProfile by remember { mutableStateOf<Profile?>(null) }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val profile = pendingProfile
        pendingProfile = null
        if (result.resultCode == Activity.RESULT_OK && profile != null) {
            controller.connect(profile)
        } else {
            controller.showMessage(context.getString(R.string.tv_error_vpn_consent_required))
        }
    }

    return remember(controller, launcher) {
        { profile ->
            val consent = VpnService.prepare(context)
            if (consent != null) {
                pendingProfile = profile
                launcher.launch(consent)
            } else {
                controller.connect(profile)
            }
        }
    }
}
