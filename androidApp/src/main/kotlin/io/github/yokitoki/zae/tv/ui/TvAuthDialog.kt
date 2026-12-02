package io.github.yokitoki.zae.tv.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.tv.R

/**
 * Диалог ввода логина и пароля на Android TV.
 *
 * На телевизоре нет физической клавиатуры, поэтому ввод идёт через
 * экранную клавиатуру. Диалог сам вызывает её: при появлении фокус ставится
 * в поле, а клавиатура показывается по запросу — иначе на телевизоре поле
 * остаётся пустым, а пользователь не понимает, что нажимать.
 *
 * Общий диалог приложения для этой задачи не подходит: он не умеет
 * показывать экранную клавиатуру и не подсказывает пользователю, как её
 * открыть.
 *
 * @param challenge запрос сервера.
 * @param onSubmit вызывается с введёнными значениями.
 * @param onCancel вызывается при отмене ввода.
 * @param modifier модификатор макета.
 * @param errorMessage текст ошибки, если она есть.
 */
@Composable
fun TvAuthDialog(
    challenge: AuthChallenge,
    onSubmit: (username: String, password: String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
) {
    val tokens = zaeTokens()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    val keyboard = LocalSoftwareKeyboardController.current
    val usernameRequester = remember { FocusRequester() }
    val passwordRequester = remember { FocusRequester() }

    // Фокус сразу в поле ввода, а экранная клавиатура показывается по
    // запросу: на телевизере она не открывается сама.
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching {
            if (challenge.requiresUsername) {
                usernameRequester.requestFocus()
            } else {
                passwordRequester.requestFocus()
            }
        }
    }

    AlertDialog(
        modifier = modifier.imePadding(),
        onDismissRequest = onCancel,
        title = {
            Text(
                text = challenge.prompt,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                if (challenge.requiresUsername) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(stringResource(R.string.tv_auth_username)) },
                        singleLine = true,
                        modifier = Modifier.focusRequester(usernameRequester),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Next,
                        ),
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.tv_auth_password)) },
                    singleLine = true,
                    modifier = Modifier.focusRequester(passwordRequester),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                )

                // Подсказка: на телевизоре экранная клавиатура не очевидна.
                Text(
                    text = stringResource(R.string.tv_keyboard_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.onSurfaceVariant,
                )

                TextButton(
                    onClick = { keyboard?.show() },
                    modifier = Modifier.padding(top = tokens.spacing.small),
                ) {
                    Text(stringResource(R.string.tv_show_keyboard))
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(username, password) }) {
                Text(stringResource(R.string.tv_auth_submit))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.tv_auth_cancel))
            }
        },
    )
}

/**
 * Диалог ввода одноразового кода на Android TV.
 *
 * Устройство ввода то же, что и у [TvAuthDialog]: поле получает фокус, а
 * экранная клавиатура показывается по запросу пользователя.
 *
 * @param challenge запрос сервера с кодом.
 * @param onSubmit вызывается с введённым кодом.
 * @param onCancel вызывается при отмене ввода.
 * @param modifier модификатор макета.
 * @param errorMessage текст ошибки, если она есть.
 */
@Composable
fun TvOtpDialog(
    challenge: AuthChallenge.DynamicChallenge,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
) {
    val tokens = zaeTokens()
    var code by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current
    val codeRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { codeRequester.requestFocus() }
    }

    AlertDialog(
        modifier = modifier.imePadding(),
        onDismissRequest = onCancel,
        title = {
            Text(
                text = challenge.prompt,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { value ->
                        code = value.filter { it.isDigit() }.take(challenge.codeLength)
                    },
                    label = { Text(stringResource(R.string.tv_auth_code)) },
                    singleLine = true,
                    modifier = Modifier.focusRequester(codeRequester),
                    visualTransformation = if (challenge.masked) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done,
                    ),
                )

                Text(
                    text = stringResource(R.string.tv_keyboard_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.onSurfaceVariant,
                )

                TextButton(
                    onClick = { keyboard?.show() },
                    modifier = Modifier.padding(top = tokens.spacing.small),
                ) {
                    Text(stringResource(R.string.tv_show_keyboard))
                }

                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(code) },
                enabled = code.length == challenge.codeLength,
            ) {
                Text(stringResource(R.string.tv_auth_code_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.tv_auth_cancel))
            }
        },
    )
}
