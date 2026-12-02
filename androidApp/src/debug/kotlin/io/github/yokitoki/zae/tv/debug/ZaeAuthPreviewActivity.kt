package io.github.yokitoki.zae.tv.debug

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.tv.ui.TvAuthDialog
import io.github.yokitoki.zae.tv.ui.TvOtpDialog

/**
 * Отладочный экран для проверки экранной клавиатуры на телевизоре.
 *
 * Собирается только в debug-варианте. Нужен потому, что окно ввода
 * учётных данных показывает сервер: без реального сервера проверить
 * экранную клавиатуру и приём ввода иначе не на чем.
 *
 * Запуск:
 *
 * ```
 * adb shell am start -n io.github.yokitoki.zae.tv/.debug.ZaeAuthPreviewActivity
 * ```
 */
class ZaeAuthPreviewActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_CREDENTIALS

        setContent {
            if (mode == MODE_OTP) {
                TvOtpDialog(
                    challenge = AuthChallenge.DynamicChallenge(
                        prompt = "Введите код из сообщения",
                        codeLength = 6,
                        masked = true,
                    ),
                    onSubmit = { code ->
                        Log.i(TAG, "OTP принят: $code")
                        finish()
                    },
                    onCancel = { finish() },
                )
            } else {
                TvAuthDialog(
                    challenge = AuthChallenge.UsernamePassword(
                        prompt = "Логин и пароль",
                    ),
                    onSubmit = { username, password ->
                        Log.i(TAG, "Учётные данные приняты: $username / $password")
                        finish()
                    },
                    onCancel = { finish() },
                )
            }
        }
    }

    private companion object {
        /** Тег журнала. */
        const val TAG = "ZaeTv"

        /** Режим экрана: логин и пароль. */
        const val MODE_CREDENTIALS = "credentials"

        /** Режим экрана: одноразовый код. */
        const val MODE_OTP = "otp"

        /** Параметр запуска: режим экрана. */
        const val EXTRA_MODE = "mode"
    }
}
