package io.github.yokitoki.zae.shared.design.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.AuthChallenge
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.auth_cancel
import io.github.yokitoki.zae.shared.resources.auth_code
import io.github.yokitoki.zae.shared.resources.auth_code_confirm
import io.github.yokitoki.zae.shared.resources.auth_password
import io.github.yokitoki.zae.shared.resources.auth_submit
import io.github.yokitoki.zae.shared.resources.auth_username
import org.jetbrains.compose.resources.stringResource

/**
 * Диалог ввода логина и пароля.
 *
 * Общий компонент: и Android TV, и macOS показывают одно и то же окно.
 * Различается только способ ввода, который задаёт платформа.
 *
 * @param challenge запрос сервера.
 * @param onSubmit вызывается с введёнными значениями.
 * @param onCancel вызывается при отмене ввода.
 */
@Composable
fun AuthDialog(
    challenge: AuthChallenge,
    onSubmit: (username: String, password: String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
) {
    val tokens = zaeTokens()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Поле, которое нужно заполнить, получает фокус сразу, а экранная
    // клавиатура поднимается: иначе на телевизоре пользователь оказывается
    // перед пустым диалогом без возможности ввести логин.
    LaunchedEffect(challenge) {
        if (challenge.requiresUsername) {
            usernameFocus.requestFocus()
        } else {
            passwordFocus.requestFocus()
        }
        keyboard?.show()
    }
    val usernameLabel = stringResource(Res.string.auth_username)
    val passwordLabel = stringResource(Res.string.auth_password)
    val submitLabel = stringResource(Res.string.auth_submit)
    val cancelLabel = stringResource(Res.string.auth_cancel)

    AlertDialog(
        modifier = modifier,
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
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                if (challenge.requiresUsername) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text(usernameLabel) },
                        singleLine = true,
                        modifier = Modifier.focusRequester(usernameFocus),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Next,
                        ),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                            onNext = { passwordFocus.requestFocus() },
                        ),
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(passwordLabel) },
                    singleLine = true,
                    modifier = Modifier.focusRequester(passwordFocus),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.danger,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(username, password) }) {
                Text(submitLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(cancelLabel)
            }
        },
    )
}

/**
 * Экран ввода одноразового кода.
 *
 * @param challenge запрос сервера с кодом.
 * @param onSubmit вызывается с введённым кодом.
 * @param onCancel вызывается при отмене ввода.
 */
@Composable
fun OtpScreen(
    challenge: AuthChallenge.DynamicChallenge,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    errorMessage: String? = null,
) {
    val tokens = zaeTokens()
    var code by remember { mutableStateOf("") }
    val codeFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // Код вводится с клавиатуры: поле сразу получает фокус, а клавиатура
    // поднимается.
    LaunchedEffect(challenge) {
        codeFocus.requestFocus()
        keyboard?.show()
    }
    val codeLabel = stringResource(Res.string.auth_code)
    val confirmLabel = stringResource(Res.string.auth_code_confirm)
    val cancelLabel = stringResource(Res.string.auth_cancel)

    AlertDialog(
        modifier = modifier,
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
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
            ) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { value ->
                        code = value.filter { it.isDigit() }.take(challenge.codeLength)
                    },
                    label = { Text(codeLabel) },
                    singleLine = true,
                    modifier = Modifier.focusRequester(codeFocus),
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
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.colors.danger,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSubmit(code) },
                enabled = code.length == challenge.codeLength,
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(cancelLabel)
            }
        },
    )
}
