package io.github.yokitoki.zae.shared.db

import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.RemoteEndpoint
import io.github.yokitoki.zae.shared.domain.TransportProtocol
import io.github.yokitoki.zae.shared.ovpn.ProfileMetadataStore

/**
 * Хранилище метаданных профилей поверх SQLDelight.
 *
 * Секретов в таблице нет: сохраняются только поля, нужные интерфейсу.
 */
class SqlDelightProfileMetadataStore(
    private val database: ZaeDatabase,
) : ProfileMetadataStore {

    private val queries get() = database.zaeDatabaseQueries

    override fun save(metadata: ProfileMetadata) {
        queries.transaction {
            queries.insert(
                id = metadata.id.value,
                name = metadata.name,
                tunnel_type = metadata.tunnelType.name,
                protocol = metadata.protocol?.name,
                remotes = encodeRemotes(metadata.remotes),
                ciphers = metadata.ciphers.joinToString(","),
                requires_auth = if (metadata.requiresAuth) 1L else 0L,
                has_static_challenge = if (metadata.hasStaticChallenge) 1L else 0L,
                has_comp_lzo = if (metadata.hasCompLzo) 1L else 0L,
                has_redirect_gateway = if (metadata.hasRedirectGateway) 1L else 0L,
                route_count = metadata.routeCount.toLong(),
                config_file_name = metadata.configFileName,
                imported_at = metadata.importedAt,
                last_used_at = metadata.lastUsedAt,
                ipv6_allowed = if (metadata.ipv6Allowed) 1L else 0L,
            )
        }
    }

    override fun find(profileId: ProfileId): ProfileMetadata? =
        queries.selectById(profileId.value).executeAsOneOrNull()?.toMetadata()

    override fun all(): List<ProfileMetadata> =
        queries.selectAll().executeAsList().map { it.toMetadata() }

    override fun exists(profileId: ProfileId): Boolean =
        queries.selectById(profileId.value).executeAsOneOrNull() != null

    override fun delete(profileId: ProfileId) {
        queries.transaction {
            queries.delete(profileId.value)
        }
    }

    /** Отмечает профиль как использованный сейчас. */
    fun markUsed(profileId: ProfileId, timestamp: Long) {
        queries.updateLastUsed(timestamp, profileId.value)
    }

    /** Записывает запись в историю импорта. */
    fun recordImport(profileId: ProfileId, timestamp: Long, sourceName: String?) {
        queries.insertImportLog(profileId.value, timestamp, sourceName)
    }

    /** История импорта, свежие записи первыми. */
    fun importHistory(): List<ImportLogEntry> =
        queries.selectImportLog().executeAsList().map {
            ImportLogEntry(
                profileId = ProfileId(it.profile_id),
                importedAt = it.imported_at,
                sourceName = it.source_name,
            )
        }

    private fun encodeRemotes(remotes: List<RemoteEndpoint>): String =
        remotes.joinToString(";") { remote ->
            listOf(
                remote.host.replace(';', '_'),
                remote.port.toString(),
                remote.protocol.name,
            ).joinToString(":")
        }
}

/** Запись истории импорта. */
data class ImportLogEntry(
    val profileId: ProfileId,
    val importedAt: Long,
    val sourceName: String?,
)

/**
 * Преобразует строку таблицы в метаданные профиля.
 */
private fun Profile_metadata.toMetadata(): ProfileMetadata = ProfileMetadata(
    id = ProfileId(id),
    name = name,
    remotes = decodeRemotes(remotes),
    protocol = protocol?.let { name -> TransportProtocol.entries.firstOrNull { it.name == name } },
    ciphers = ciphers.split(',').filter { it.isNotBlank() },
    requiresAuth = requires_auth != 0L,
    hasStaticChallenge = has_static_challenge != 0L,
    hasCompLzo = has_comp_lzo != 0L,
    hasRedirectGateway = has_redirect_gateway != 0L,
    routeCount = route_count.toInt(),
    configFileName = config_file_name,
    importedAt = imported_at,
    lastUsedAt = last_used_at,
    ipv6Allowed = ipv6_allowed != 0L,
)

private fun decodeRemotes(text: String): List<RemoteEndpoint> =
    text.split(';')
        .filter { it.isNotBlank() }
        .mapNotNull { entry ->
            val parts = entry.split(':')
            if (parts.size < 2) {
                return@mapNotNull null
            }
            val port = parts[1].toIntOrNull() ?: return@mapNotNull null
            val protocol = parts.getOrNull(2)
                ?.let { name -> TransportProtocol.entries.firstOrNull { it.name == name } }
                ?: TransportProtocol.UDP
            RemoteEndpoint(host = parts[0], port = port, protocol = protocol)
        }
