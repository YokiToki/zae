package io.github.yokitoki.zae.shared.domain

import kotlinx.serialization.Serializable

/**
 * Запрос сервера на учётные данные.
 *
 * Модель описывает, **что** сервер хочет получить, и не содержит введённых
 * значений: секрет живёт только в ответе пользователя и сразу передаётся
 * ядру.
 */
@Serializable
sealed interface AuthChallenge {

    /** Текст приглашения, который показывается пользователю. */
    val prompt: String

    /** Требуется ли логин вместе с паролем. */
    val requiresUsername: Boolean
        get() = false

    /** Требуется ли одноразовый код. */
    val isDynamic: Boolean
        get() = false

    /**
     * Запрос логина и пароля.
     *
     * Некоторые серверы просят только пароль: логин при этом уже известен
     * из профиля или сохранён. Поэтому требование логина задаётся явно,
     * а не выводится из самого факта запроса.
     */
    @Serializable
    data class UsernamePassword(
        override val prompt: String = "Логин и пароль",
        val passwordPrompt: String = "Пароль",
        val rememberUsername: Boolean = false,
        override val requiresUsername: Boolean = true,
    ) : AuthChallenge

    /**
     * Динамический запрос: одноразовый код, приходящий в сообщении сервера.
     */
    @Serializable
    data class DynamicChallenge(
        override val prompt: String = "Одноразовый код",
        val codeLength: Int = 6,
        val masked: Boolean = true,
    ) : AuthChallenge {
        init {
            require(codeLength in 1..16) { "Недопустимая длина кода: $codeLength" }
        }

        override val isDynamic: Boolean get() = true
    }

    /**
     * Статический запрос: ответ на заранее известный серверу вопрос.
     */
    @Serializable
    data class StaticChallenge(
        override val prompt: String = "Ответ на вопрос сервера",
        val echo: Boolean = false,
    ) : AuthChallenge

    companion object {
        /**
         * Строит запрос по признакам, которые присылает ядро.
         *
         * Ядро различает запросы по флагам, а не по названию метода, поэтому
         * решение о типе принимается здесь — в одном месте.
         */
        fun from(
            prompt: String,
            wantsUsername: Boolean,
            wantsPassword: Boolean,
            isDynamic: Boolean,
            isStatic: Boolean,
        ): AuthChallenge = when {
            isDynamic -> DynamicChallenge(prompt = prompt)
            isStatic -> StaticChallenge(prompt = prompt)
            wantsUsername || wantsPassword ->
                UsernamePassword(prompt = prompt, requiresUsername = wantsUsername)
            else -> UsernamePassword(prompt = prompt)
        }
    }
}

/**
 * Ответ пользователя на запрос сервера.
 *
 * Значения секретов живут только в этом объекте: он передаётся ядру и
 * освобождается сразу после отправки.
 */
@Serializable
sealed interface AuthResponse {

    /** Логин и пароль. */
    @Serializable
    data class Credentials(
        val username: String,
        val password: String,
    ) : AuthResponse

    /** Одноразовый код. */
    @Serializable
    data class DynamicCode(val code: String) : AuthResponse

    /** Ответ на статический вопрос. */
    @Serializable
    data class StaticAnswer(val answer: String) : AuthResponse
}
