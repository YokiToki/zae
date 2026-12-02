package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.ovpn.InMemoryProfileMetadataStore
import io.github.yokitoki.zae.shared.ovpn.Ipv6Policy
import io.github.yokitoki.zae.shared.ovpn.Ipv6TogglePolicy
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки включения IPv6 в интерфейсе.
 *
 * Переключатель доступен только раздельному туннелю: в полном туннеле
 * IPv6 всё равно блокируется политикой безопасности.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Ipv6ToggleTest {

    @Test
    fun `действие переключателя меняет политику в метаданных`() = runTest {
        val store = InMemoryProfileMetadataStore()
        val holder = profilesHolder(this, store)
        holder.importProfile("Раздельный", SPLIT_CONFIG)
        advanceUntilIdle()
        val id = holder.state.value.profiles.first().id

        holder.setIpv6Allowed(id, true)
        advanceUntilIdle()

        assertTrue(store.find(id)!!.ipv6Allowed)
        assertTrue(holder.state.value.profiles.first().metadata.ipv6Allowed)
    }

    @Test
    fun `выключение переключателя возвращает блокировку`() = runTest {
        val store = InMemoryProfileMetadataStore()
        val holder = profilesHolder(this, store)
        holder.importProfile("Раздельный", SPLIT_CONFIG)
        advanceUntilIdle()
        val id = holder.state.value.profiles.first().id
        holder.setIpv6Allowed(id, true)
        advanceUntilIdle()

        holder.setIpv6Allowed(id, false)
        advanceUntilIdle()

        assertFalse(store.find(id)!!.ipv6Allowed)
    }

    @Test
    fun `переключение меняет состояние на противоположное`() = runTest {
        val store = InMemoryProfileMetadataStore()
        val holder = profilesHolder(this, store)
        holder.importProfile("Раздельный", SPLIT_CONFIG)
        advanceUntilIdle()
        val id = holder.state.value.profiles.first().id

        holder.toggleIpv6(id)
        advanceUntilIdle()
        assertTrue(store.find(id)!!.ipv6Allowed)

        holder.toggleIpv6(id)
        advanceUntilIdle()
        assertFalse(store.find(id)!!.ipv6Allowed)
    }

    @Test
    fun `для полного туннеля политика остаётся выключенной`() = runTest {
        val store = InMemoryProfileMetadataStore()
        val holder = profilesHolder(this, store)
        holder.importProfile("Полный", FULL_CONFIG)
        advanceUntilIdle()
        val id = holder.state.value.profiles.first().id

        holder.setIpv6Allowed(id, true)
        advanceUntilIdle()

        assertFalse(store.find(id)!!.ipv6Allowed)
        assertFalse(holder.state.value.profiles.first().metadata.ipv6Allowed)
    }

    @Test
    fun `переключатель доступен только раздельному туннелю`() {
        assertTrue(Ipv6TogglePolicy.isToggleAvailable(splitMetadata()))
        assertFalse(Ipv6TogglePolicy.isToggleAvailable(fullMetadata()))
    }

    @Test
    fun `полный туннель не разрешает IPv6 даже по запросу`() {
        assertFalse(Ipv6TogglePolicy.resolve(fullMetadata(), requested = true))
        assertTrue(Ipv6TogglePolicy.resolve(splitMetadata(), requested = true))
        assertFalse(Ipv6TogglePolicy.resolve(splitMetadata(), requested = false))
    }

    @Test
    fun `политика по умолчанию выключена`() {
        assertFalse(splitMetadata().ipv6Allowed)
        assertFalse(fullMetadata().ipv6Allowed)
    }

    @Test
    fun `директива политики соответствует состоянию профиля`() {
        val split = Ipv6TogglePolicy.withIpv6(splitMetadata(), allowed = true)

        val config = Ipv6Policy.apply("client\nremote vpn.example.com 1194\n", split.ipv6Allowed)

        assertTrue(config.contains(Ipv6Policy.ALLOW))
        assertTrue(Ipv6Policy.isAllowed(config))
    }

    @Test
    fun `выключенная политика блокирует IPv6 директивой`() {
        val split = Ipv6TogglePolicy.withIpv6(splitMetadata(), allowed = false)

        val config = Ipv6Policy.apply("client\nremote vpn.example.com 1194\n", split.ipv6Allowed)

        assertTrue(config.contains(Ipv6Policy.BLOCK))
        assertFalse(Ipv6Policy.isAllowed(config))
    }

    /** Holder экрана профилей на тестовом хранилище. */
    private fun profilesHolder(
        scope: TestScope,
        store: InMemoryProfileMetadataStore,
    ): ProfilesStateHolder {
        val storage = FakeProfileStorage(SPLIT_CONFIG)
        return ProfilesStateHolder(
            importer = ProfileImporter(storage, store),
            metadataStore = store,
            scope = scope,
        )
    }

    /** Метаданные раздельного туннеля. */
    private fun splitMetadata() = ProfileMetadata(
        id = ProfileId("split"),
        name = "Раздельный",
        hasRedirectGateway = false,
    )

    /** Метаданные полного туннеля. */
    private fun fullMetadata() = ProfileMetadata(
        id = ProfileId("full"),
        name = "Полный",
        hasRedirectGateway = true,
    )

    private companion object {
        const val SPLIT_CONFIG = "client\nremote vpn.example.com 1194\n"
        const val FULL_CONFIG = "client\nremote vpn.example.com 1194\nredirect-gateway def1\n"
    }
}
