package io.github.yokitoki.zae.shared.diagnostics

/**
 * Маскирование секретов в текстах, попадающих в логи и отчёты.
 *
 * Правило простое: любое известное секретное значение заменяется на
 * маркер, а последовательности, похожие на пароль или ключ, скрываются
 * даже если их точное значение неизвестно.
 *
 * Класс не хранит секреты: он работает по переданным маскам и по
 * регулярным выражениям.
 */
object SecretRedactor {

    /** Маркер, заменяющий секрет. */
    const val MASK: String = "***"

    /**
     * Регулярные выражения, маскирующие типичные секреты.
     *
     * Порядок важен: сначала маскируются самые специфичные конструкции.
     */
    private val patterns: List<Regex> = listOf(
        // `auth-user-pass` с содержимым, `password=`, `passwd:` и подобное.
        Regex("(?i)(password|passwd|pass|pwd|secret|token|auth[-_]?token)\\s*[:=]\\s*\\S+"),
        // Значение директивы `auth-token`.
        Regex("(?i)(auth-token)\\s+\\S+"),
        // Приватный ключ в тексте (несколько строк подряд).
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"),
        // Пароль в командной строке: `--password значение`.
        Regex("(?i)(--password|--pass|--token|--secret)\\s+\\S+"),
        // URI с паролем: `scheme://user:password@host`.
        Regex("(?i)([a-z][a-z0-9+.-]*://[^:/\\s]+:)([^@/\\s]+)(@)"),
    )

    /**
     * Маскирует секреты в строке.
     *
     * @param text исходный текст.
     * @param knownSecrets точные значения, которые нужно скрыть.
     */
    fun redact(text: String, knownSecrets: Collection<String> = emptyList()): String {
        var result = text

        // Точные значения маскируются первыми: иначе регулярное выражение
        // может закрыть только часть секрета.
        knownSecrets
            .filter { it.isNotBlank() }
            .sortedByDescending { it.length }
            .forEach { secret ->
                result = result.replace(secret, MASK)
            }

        patterns.forEach { pattern ->
            result = pattern.replace(result) { match ->
                val groups = match.groupValues
                // Группы, начинающиеся с имени параметра, сохраняются:
                // в логе полезно видеть, какое именно поле было закрыто.
                val named = groups.drop(1).filter { it.isNotEmpty() }
                val head = named.firstOrNull { it.endsWith(":") || it.endsWith("=") }
                if (head != null) {
                    head + MASK
                } else {
                    MASK
                }
            }
        }

        return result
    }

    /**
     * Маскирует секреты в списке строк.
     */
    fun redactAll(lines: List<String>, knownSecrets: Collection<String> = emptyList()): List<String> =
        lines.map { redact(it, knownSecrets) }
}
