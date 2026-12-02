package io.github.yokitoki.zae.shared.ovpn

import io.github.yokitoki.zae.shared.domain.ImportRejectionReason
import io.github.yokitoki.zae.shared.domain.RemoteEndpoint
import io.github.yokitoki.zae.shared.domain.TransportProtocol

/**
 * Метаданные конфигурации `.ovpn`.
 *
 * В метаданные попадает только то, что безопасно показывать и хранить:
 * ни паролей, ни одноразовых кодов, ни содержимого сертификатов.
 */
data class OvpnMetadata(
    val name: String,
    val remotes: List<RemoteEndpoint> = emptyList(),
    val protocol: TransportProtocol? = null,
    val ciphers: List<String> = emptyList(),
    val requiresAuth: Boolean = false,
    val hasStaticChallenge: Boolean = false,
    val hasCompLzo: Boolean = false,
    val hasRedirectGateway: Boolean = false,
    val routeCount: Int = 0,
    val directiveCount: Int = 0,
)

/**
 * Результат разбора конфигурации.
 */
sealed interface OvpnParseResult {

    /** Конфигурация разобрана, метаданные получены. */
    data class Success(val metadata: OvpnMetadata) : OvpnParseResult

    /** Конфигурация отклонена. */
    data class Failure(
        val reason: ImportRejectionReason,
        val detail: String,
    ) : OvpnParseResult
}

/**
 * Разбор метаданных конфигурации `.ovpn`.
 *
 * Разбор выполняется на стороне клиента и служит только для показа и
 * хранения метаданных. Окончательным источником истины о допустимости
 * конфигурации остаётся проверка ядра (`eval_config()`).
 *
 * Тело встроенных блоков (`<ca>`, `<cert>`, `<key>` и прочие) не
 * разбирается: содержимое сертификатов и ключей не извлекается и не
 * попадает в метаданные.
 */
object OvpnMetadataParser {

    /**
     * Разбирает конфигурацию.
     *
     * @param text содержимое файла `.ovpn`.
     * @param fallbackName имя профиля, если в конфигурации нет директивы `name`.
     */
    fun parse(text: String, fallbackName: String): OvpnParseResult {
        if (text.toByteArray(Charsets.UTF_8).size > OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES) {
            return OvpnParseResult.Failure(
                ImportRejectionReason.FILE_TOO_LARGE,
                "Файл конфигурации больше " +
                    "${OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES} байт",
            )
        }

        val remotes = mutableListOf<RemoteEndpoint>()
        val ciphers = mutableListOf<String>()
        var protocol: TransportProtocol? = null
        var requiresAuth = false
        var hasStaticChallenge = false
        var hasCompLzo = false
        var hasRedirectGateway = false
        var routeCount = 0
        var directiveCount = 0
        var name: String? = null

        var inInlineBlock = false

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()

            if (inInlineBlock) {
                // Тело встроенного блока пропускается целиком: там могут
                // лежать сертификаты, ключи и учётные данные.
                if (line.startsWith("</")) {
                    inInlineBlock = false
                }
                continue
            }

            if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) {
                continue
            }

            if (line.startsWith("<")) {
                // Начало встроенного блока: содержимое не разбирается.
                inInlineBlock = true
                continue
            }

            val parts = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (parts.isEmpty()) {
                continue
            }

            val directive = parts[0].lowercase()
            val arguments = parts.drop(1)

            directiveCount++
            if (directiveCount > OvpnDirectiveAllowlist.MAX_DIRECTIVES) {
                return OvpnParseResult.Failure(
                    ImportRejectionReason.TOO_MANY_DIRECTIVES,
                    "В конфигурации больше ${OvpnDirectiveAllowlist.MAX_DIRECTIVES} директив",
                )
            }

            val rejection = OvpnDirectiveAllowlist.rejectReason(directive, arguments)
            if (rejection != null) {
                return OvpnParseResult.Failure(
                    ImportRejectionReason.UNSUPPORTED_DIRECTIVE,
                    rejection,
                )
            }

            when (directive) {
                "name" -> if (arguments.isNotEmpty()) {
                    name = arguments.joinToString(" ")
                }

                "proto" -> if (arguments.isNotEmpty()) {
                    protocol = parseProtocol(arguments[0])
                }

                "remote" -> {
                    val endpoint = parseRemote(arguments, protocol)
                    if (endpoint != null) {
                        remotes += endpoint
                    }
                }

                "cipher", "data-ciphers", "data-ciphers-fallback" -> {
                    arguments.forEach { argument ->
                        // Список шифров задаётся через двоеточие:
                        // `data-ciphers AES-256-GCM:AES-128-GCM`.
                        argument.split(':').forEach { cipher ->
                            val trimmed = cipher.trim()
                            if (trimmed.isNotBlank() && trimmed !in ciphers) {
                                ciphers += trimmed
                            }
                        }
                    }
                }

                "auth-user-pass" -> requiresAuth = true

                "static-challenge" -> hasStaticChallenge = true

                "comp-lzo", "compress" -> hasCompLzo = true

                "redirect-gateway", "redirect-private" -> hasRedirectGateway = true

                "route", "route-ipv6" -> routeCount++
            }
        }

        if (remotes.isEmpty()) {
            return OvpnParseResult.Failure(
                ImportRejectionReason.UNKNOWN_FORMAT,
                "Файл не похож на конфигурацию OpenVPN: не найдено ни одной директивы remote",
            )
        }

        return OvpnParseResult.Success(
            OvpnMetadata(
                name = name?.takeIf { it.isNotBlank() } ?: fallbackName,
                remotes = remotes,
                protocol = protocol,
                ciphers = ciphers,
                requiresAuth = requiresAuth,
                hasStaticChallenge = hasStaticChallenge,
                hasCompLzo = hasCompLzo,
                hasRedirectGateway = hasRedirectGateway,
                routeCount = routeCount,
                directiveCount = directiveCount,
            ),
        )
    }

    /**
     * Разбирает адрес сервера.
     *
     * Формат: `remote host port [proto]`. Порт и протокол необязательны:
     * при отсутствии порта используется стандартный для протокола.
     */
    private fun parseRemote(
        arguments: List<String>,
        defaultProtocol: TransportProtocol?,
    ): RemoteEndpoint? {
        val host = arguments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        var port: Int? = null
        var protocol = defaultProtocol

        for (argument in arguments.drop(1)) {
            val asInt = argument.toIntOrNull()
            if (asInt != null && port == null) {
                port = asInt
                continue
            }
            parseProtocol(argument)?.let { protocol = it }
        }

        val effectiveProtocol = protocol ?: TransportProtocol.UDP
        val effectivePort = port ?: defaultPort(effectiveProtocol)
        if (effectivePort !in 1..65535) {
            return null
        }

        return RemoteEndpoint(
            host = host,
            port = effectivePort,
            protocol = effectiveProtocol,
        )
    }

    /** Разбирает имя протокола транспорта. */
    private fun parseProtocol(value: String): TransportProtocol? = when (value.lowercase()) {
        "udp", "udp4", "udp6" -> TransportProtocol.UDP
        "tcp", "tcp4", "tcp6" -> TransportProtocol.TCP
        "tcp-client", "tcp-client4", "tcp-client6" -> TransportProtocol.TCP_CLIENT
        else -> null
    }

    /** Стандартный порт протокола. */
    private fun defaultPort(protocol: TransportProtocol): Int = when (protocol) {
        TransportProtocol.UDP -> 1194
        TransportProtocol.TCP, TransportProtocol.TCP_CLIENT -> 443
    }
}
