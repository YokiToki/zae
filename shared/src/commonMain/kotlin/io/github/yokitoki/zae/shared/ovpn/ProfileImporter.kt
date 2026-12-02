package io.github.yokitoki.zae.shared.ovpn

import io.github.yokitoki.zae.shared.domain.DomainError
import io.github.yokitoki.zae.shared.domain.ImportRejectionReason
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata

/**
 * Результат импорта профиля.
 */
sealed interface ImportResult {

    /** Профиль импортирован. */
    data class Success(val profile: Profile) : ImportResult

    /** Импорт отклонён. */
    data class Failure(val error: DomainError.ProfileImportError) : ImportResult
}

/**
 * Импорт, переименование и удаление профилей.
 *
 * Порядок работы при импорте:
 * 1. проверка лимитов и allowlist директив;
 * 2. разбор метаданных;
 * 3. запись файла в приватный каталог с правами `0600`;
 * 4. сохранение метаданных профиля.
 */
class ProfileImporter(
    private val storage: ProfileStorage,
    private val metadataStore: ProfileMetadataStore,
    private val clock: () -> Long = { 0L },
) {

    /**
     * Импортирует конфигурацию.
     *
     * @param suggestedName имя профиля, если конфигурация не содержит `name`.
     * @param content содержимое файла `.ovpn`.
     */
    fun import(suggestedName: String, content: String): ImportResult {
        if (content.toByteArray(Charsets.UTF_8).size > OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES) {
            return failure(
                ImportRejectionReason.FILE_TOO_LARGE,
                "Файл конфигурации больше ${OvpnDirectiveAllowlist.MAX_FILE_SIZE_BYTES} байт",
            )
        }

        val parsed = OvpnMetadataParser.parse(content, suggestedName)
        if (parsed is OvpnParseResult.Failure) {
            return failure(parsed.reason, parsed.detail)
        }
        val metadata = (parsed as OvpnParseResult.Success).metadata

        val name = metadata.name.trim().ifEmpty { suggestedName }
        val id = uniqueId(name)

        storage.ensureReady()
        val fileName = "$id.ovpn"
        storage.write(fileName, content)

        val profileMetadata = ProfileMetadata(
            id = id,
            name = name,
            remotes = metadata.remotes,
            protocol = metadata.protocol,
            ciphers = metadata.ciphers,
            requiresAuth = metadata.requiresAuth,
            hasStaticChallenge = metadata.hasStaticChallenge,
            hasCompLzo = metadata.hasCompLzo,
            hasRedirectGateway = metadata.hasRedirectGateway,
            routeCount = metadata.routeCount,
            configFileName = fileName,
            importedAt = clock(),
        )

        metadataStore.save(profileMetadata)

        return ImportResult.Success(
            Profile(metadata = profileMetadata, configPath = fileName),
        )
    }

    /**
     * Переименовывает профиль.
     *
     * Файл конфигурации не меняется: его имя остаётся производным от
     * идентификатора, чтобы переименование не ломало ссылку на файл.
     */
    fun rename(profileId: ProfileId, newName: String): ImportResult {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            return failure(
                ImportRejectionReason.UNKNOWN_FORMAT,
                "Имя профиля не может быть пустым",
            )
        }

        val existing = metadataStore.find(profileId)
            ?: return failure(
                ImportRejectionReason.UNKNOWN_FORMAT,
                "Профиль не найден: ${profileId.value}",
            )

        val updated = existing.copy(name = trimmed)
        metadataStore.save(updated)
        return ImportResult.Success(
            Profile(metadata = updated, configPath = configFileName(profileId)),
        )
    }

    /**
     * Удаляет профиль: файл конфигурации и метаданные.
     */
    fun delete(profileId: ProfileId): ImportResult {
        val existing = metadataStore.find(profileId)
            ?: return failure(
                ImportRejectionReason.UNKNOWN_FORMAT,
                "Профиль не найден: ${profileId.value}",
            )

        val fileName = configFileName(profileId)
        if (storage.exists(fileName)) {
            storage.delete(fileName)
        }
        metadataStore.delete(profileId)

        return ImportResult.Success(
            Profile(metadata = existing, configPath = null),
        )
    }

    /** Имя файла конфигурации по идентификатору профиля. */
    fun configFileName(profileId: ProfileId): String = "${profileId.value}.ovpn"

    private fun failure(reason: ImportRejectionReason, detail: String): ImportResult.Failure =
        ImportResult.Failure(DomainError.ProfileImportError(reason, detail))

    /**
     * Подбирает уникальный идентификатор профиля.
     *
     * Два профиля с одинаковым именем не конфликтуют: ко второму добавляется
     * порядковый номер.
     */
    private fun uniqueId(name: String): ProfileId {
        val base = slug(name)
        if (!metadataStore.exists(ProfileId(base))) {
            return ProfileId(base)
        }
        var index = 2
        while (metadataStore.exists(ProfileId("$base-$index"))) {
            index++
        }
        return ProfileId("$base-$index")
    }

    /** Превращает имя профиля в безопасный идентификатор. */
    private fun slug(name: String): String {
        val transliterated = buildString {
            var previousWasDash = false
            for (character in name.lowercase()) {
                val mapped = when (character) {
                    in 'a'..'z' -> character.toString()
                    in '0'..'9' -> character.toString()
                    'а' -> "a"
                    'б' -> "b"
                    'в' -> "v"
                    'г' -> "g"
                    'д' -> "d"
                    'е' -> "e"
                    'ё' -> "e"
                    'ж' -> "zh"
                    'з' -> "z"
                    'и' -> "i"
                    'й' -> "i"
                    'к' -> "k"
                    'л' -> "l"
                    'м' -> "m"
                    'н' -> "n"
                    'о' -> "o"
                    'п' -> "p"
                    'р' -> "r"
                    'с' -> "s"
                    'т' -> "t"
                    'у' -> "u"
                    'ф' -> "f"
                    'х' -> "h"
                    'ц' -> "c"
                    'ч' -> "ch"
                    'ш' -> "sh"
                    'щ' -> "sch"
                    'ъ' -> "-"
                    'ы' -> "y"
                    'ь' -> "-"
                    'э' -> "e"
                    'ю' -> "yu"
                    'я' -> "ya"
                    ' ', '_', '.', '-', '\t' -> "-"
                    else -> "-"
                }
                if (mapped == "-") {
                    if (previousWasDash) {
                        continue
                    }
                    previousWasDash = true
                } else {
                    previousWasDash = false
                }
                append(mapped)
            }
        }.trim('-')

        return transliterated.ifEmpty { "profile" }
    }
}
