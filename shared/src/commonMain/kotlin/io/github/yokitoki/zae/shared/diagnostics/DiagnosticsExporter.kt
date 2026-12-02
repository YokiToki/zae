package io.github.yokitoki.zae.shared.diagnostics

import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Экспорт диагностических данных.
 *
 * В экспорт попадают только метаданные и состояние туннеля. Секретов здесь
 * нет по построению: пароли, одноразовые коды и ключи в модель не
 * попадают, а любая текстовая часть дополнительно проходит через
 * [SecretRedactor].
 */
@Serializable
data class DiagnosticsReport(
    val application: String = "zae",
    val version: String = "0.1.0",
    val platform: String = "",
    val profiles: List<ProfileSummary> = emptyList(),
    val activeSession: SessionSummary? = null,
    val notes: List<String> = emptyList(),
)

/** Сводка по профилю без секретов. */
@Serializable
data class ProfileSummary(
    val id: String,
    val name: String,
    val tunnelType: String,
    val remotes: List<String>,
    val protocol: String?,
    val requiresAuth: Boolean,
    val hasStaticChallenge: Boolean,
    val routeCount: Int,
)

/** Сводка по активной сессии без секретов. */
@Serializable
data class SessionSummary(
    val profileId: String,
    val state: String,
    val bytesIn: Long = 0,
    val bytesOut: Long = 0,
    val tunnelAddress: String? = null,
    val tunnelMtu: Int? = null,
)

/**
 * Сборщик диагностического отчёта.
 *
 * Собирает отчёт из метаданных профилей и состояния сессии и гарантирует,
 * что в текстовых полях нет секретов.
 */
class DiagnosticsExporter(
    private val json: Json = Json { prettyPrint = true; encodeDefaults = true },
) {

    /**
     * Формирует отчёт.
     *
     * @param profiles метаданные профилей.
     * @param session состояние активной сессии.
     * @param platform название платформы.
     * @param notes дополнительные заметки; текст маскируется.
     */
    fun build(
        profiles: List<ProfileMetadata>,
        session: SessionSummary? = null,
        platform: String = "",
        notes: List<String> = emptyList(),
        knownSecrets: Collection<String> = emptyList(),
    ): DiagnosticsReport = DiagnosticsReport(
        platform = platform,
        profiles = profiles.map { it.toSummary() },
        activeSession = session,
        notes = SecretRedactor.redactAll(notes, knownSecrets),
    )

    /**
     * Формирует отчёт и сериализует его в JSON.
     */
    fun buildJson(
        profiles: List<ProfileMetadata>,
        session: SessionSummary? = null,
        platform: String = "",
        notes: List<String> = emptyList(),
        knownSecrets: Collection<String> = emptyList(),
    ): String = json.encodeToString(
        build(profiles, session, platform, notes, knownSecrets),
    )

    private fun ProfileMetadata.toSummary(): ProfileSummary = ProfileSummary(
        id = id.value,
        name = name,
        tunnelType = tunnelType.name,
        remotes = remotes.map { "${it.host}:${it.port}/${it.protocol.name.lowercase()}" },
        protocol = protocol?.name,
        requiresAuth = requiresAuth,
        hasStaticChallenge = hasStaticChallenge,
        routeCount = routeCount,
    )
}
