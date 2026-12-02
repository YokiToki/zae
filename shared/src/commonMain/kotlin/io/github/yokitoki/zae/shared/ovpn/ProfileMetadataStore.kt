package io.github.yokitoki.zae.shared.ovpn

import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata

/**
 * Хранилище метаданных профилей.
 *
 * Метаданные не содержат секретов: только то, что показывается в
 * интерфейсе и попадает в экспорт данных.
 */
interface ProfileMetadataStore {

    /** Сохраняет или обновляет метаданные профиля. */
    fun save(metadata: ProfileMetadata)

    /** Возвращает метаданные профиля либо `null`. */
    fun find(profileId: ProfileId): ProfileMetadata?

    /** Возвращает все метаданные. */
    fun all(): List<ProfileMetadata>

    /** Проверяет наличие профиля. */
    fun exists(profileId: ProfileId): Boolean

    /** Удаляет метаданные профиля. */
    fun delete(profileId: ProfileId)
}

/**
 * Простое хранилище метаданных в памяти.
 *
 * Используется в тестах и как основа для хранилища на диске.
 */
class InMemoryProfileMetadataStore : ProfileMetadataStore {

    private val profiles = linkedMapOf<ProfileId, ProfileMetadata>()

    override fun save(metadata: ProfileMetadata) {
        profiles[metadata.id] = metadata
    }

    override fun find(profileId: ProfileId): ProfileMetadata? = profiles[profileId]

    override fun all(): List<ProfileMetadata> = profiles.values.toList()

    override fun exists(profileId: ProfileId): Boolean = profiles.containsKey(profileId)

    override fun delete(profileId: ProfileId) {
        profiles.remove(profileId)
    }
}
