package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.domain.AuthResponse
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.engine.DefaultTunnelEngine
import io.github.yokitoki.zae.shared.engine.FakeCoreDriver
import io.github.yokitoki.zae.shared.engine.CoreEvent
import io.github.yokitoki.zae.shared.ovpn.InMemoryProfileMetadataStore
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import io.github.yokitoki.zae.shared.ovpn.ProfileStorage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Проверки state holder экранов.
 *
 * Логика экранов проверяется без Compose-иерархии: состояние доступно
 * как обычное значение.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScreenStateHolderTest {

    @Test
    fun `holder профилей показывает импортированный профиль`() = runTest {
        val holder = profilesHolder(this)
        holder.importProfile("Рабочий сервер", CONFIG)
        advanceUntilIdle()

        val state = holder.state.value
        assertEquals(1, state.profiles.size)
        assertEquals("Рабочий сервер", state.profiles.first().name)
        assertFalse(state.isEmpty)
    }

    @Test
    fun `holder профилей сообщает об ошибке импорта`() = runTest {
        val holder = profilesHolder(this)
        holder.importProfile("Плохой", "not-a-config\n")
        advanceUntilIdle()

        assertNotNull(holder.state.value.errorMessage)
        assertTrue(holder.state.value.profiles.isEmpty())
    }

    @Test
    fun `holder профилей удаляет профиль`() = runTest {
        val holder = profilesHolder(this)
        holder.importProfile("Рабочий сервер", CONFIG)
        advanceUntilIdle()
        val id = holder.state.value.profiles.first().id

        holder.deleteProfile(id)
        advanceUntilIdle()

        assertTrue(holder.state.value.profiles.isEmpty())
    }

    @Test
    fun `holder профилей переименовывает профиль`() = runTest {
        val holder = profilesHolder(this)
        holder.importProfile("Рабочий сервер", CONFIG)
        advanceUntilIdle()
        val id = holder.state.value.profiles.first().id

        holder.renameProfile(id, "Домашний сервер")
        advanceUntilIdle()

        assertEquals("Домашний сервер", holder.state.value.profiles.first().name)
    }

    @Test
    fun `holder профилей выбирает профиль`() = runTest {
        val holder = profilesHolder(this)
        holder.importProfile("Первый", CONFIG)
        advanceUntilIdle()
        holder.importProfile("Второй", CONFIG)
        advanceUntilIdle()

        val second = holder.state.value.profiles.first { it.name == "Второй" }
        holder.selectProfile(second.id)
        advanceUntilIdle()

        assertEquals(second.id, holder.state.value.selectedProfileId)
        assertEquals(second.id, holder.state.value.orderedProfiles.first().id)
    }

    @Test
    fun `holder профилей очищает текст ошибки`() = runTest {
        val holder = profilesHolder(this)
        holder.importProfile("Плохой", "not-a-config\n")
        advanceUntilIdle()
        assertNotNull(holder.state.value.errorMessage)

        holder.dismissError()

        assertNull(holder.state.value.errorMessage)
    }

    @Test
    fun `holder соединения подключает профиль`() = runTest {
        val driver = FakeCoreDriver()
        val engine = DefaultTunnelEngine(driver, this, autoPoll = false)
        val holder = ConnectionStateHolder(engine, FakeProfileStorage(CONFIG), this)
        val profile = profile()

        holder.connect(profile)
        advanceUntilIdle()

        assertEquals(1, driver.sessions.size)
    }

    @Test
    fun `holder соединения сообщает об ошибке второго полного туннеля`() = runTest {
        val driver = FakeCoreDriver()
        val engine = DefaultTunnelEngine(driver, this, autoPoll = false)
        val holder = ConnectionStateHolder(engine, FakeProfileStorage(CONFIG), this)

        holder.connect(profile(full = true))
        advanceUntilIdle()
        holder.connect(profile(id = "second", full = true))
        advanceUntilIdle()

        assertNotNull(holder.errorMessage.value)
    }

    @Test
    fun `holder соединения отключает туннель`() = runTest {
        val driver = FakeCoreDriver()
        val engine = DefaultTunnelEngine(driver, this, autoPoll = false)
        val holder = ConnectionStateHolder(engine, FakeProfileStorage(CONFIG), this)

        holder.connect(profile())
        advanceUntilIdle()
        holder.disconnect()
        advanceUntilIdle()

        assertEquals(1, driver.stoppedSessions.size)
    }

    @Test
    fun `holder соединения восстанавливает состояние без подключения`() = runTest {
        val driver = FakeCoreDriver()
        driver.sessions["session-1"] = "profile-1"
        driver.states["session-1"] = io.github.yokitoki.zae.shared.domain.TunnelState.CONNECTED
        val engine = DefaultTunnelEngine(driver, this, autoPoll = false)
        val holder = ConnectionStateHolder(engine, FakeProfileStorage(CONFIG), this)

        holder.restoreState()
        advanceUntilIdle()

        assertNotNull(holder.screenState().session)
        assertTrue(holder.screenState().isConnected)
        assertTrue(driver.createdConfigs.isEmpty())
    }

    @Test
    fun `holder соединения передаёт ответ аутентификации`() = runTest {
        val driver = FakeCoreDriver()
        val engine = DefaultTunnelEngine(driver, this, autoPoll = false)
        val holder = ConnectionStateHolder(engine, FakeProfileStorage(CONFIG), this)

        holder.connect(profile())
        advanceUntilIdle()
        val sessionId = engine.sessions.value.first().id
        driver.emit(
            sessionId.value,
            CoreEvent.AuthRequired(
                challenge = "Введите пароль",
                dynamic = false,
                wantsUsername = false,
                wantsPassword = true,
                isStatic = false,
            ),
        )
        engine.pollOnce()

        holder.respondToAuth(AuthResponse.Credentials(username = "u", password = "p"))
        advanceUntilIdle()

        assertEquals(1, driver.credentials.size)
    }

    /** Holder экрана профилей на тестовом хранилище. */
    private fun profilesHolder(scope: TestScope): ProfilesStateHolder {
        val metadataStore = InMemoryProfileMetadataStore()
        val storage = FakeProfileStorage(CONFIG)
        return ProfilesStateHolder(
            importer = ProfileImporter(storage, metadataStore),
            metadataStore = metadataStore,
            scope = scope,
        )
    }

    /** Заготовка профиля. */
    private fun profile(id: String = "profile-1", full: Boolean = false) =
        io.github.yokitoki.zae.shared.domain.Profile(
            metadata = io.github.yokitoki.zae.shared.domain.ProfileMetadata(
                id = ProfileId(id),
                name = "Рабочий сервер",
                remotes = listOf(
                    io.github.yokitoki.zae.shared.domain.RemoteEndpoint(
                        "vpn.example.com",
                        1194,
                        io.github.yokitoki.zae.shared.domain.TransportProtocol.UDP,
                    ),
                ),
                protocol = io.github.yokitoki.zae.shared.domain.TransportProtocol.UDP,
                hasRedirectGateway = full,
            ),
            configPath = "$id.ovpn",
        )

    private companion object {
        const val CONFIG = "client\nremote vpn.example.com 1194\n"
    }
}

/**
 * Хранилище профилей в памяти: достаточно для проверки state holder.
 */
internal class FakeProfileStorage(
    private val content: String,
) : ProfileStorage {

    private val files = mutableMapOf<String, String>(
        "profile-1.ovpn" to content,
        "second.ovpn" to content,
    )

    override fun ensureReady() = Unit

    override fun list(): List<String> = files.keys.toList()

    override fun exists(name: String): Boolean = files.containsKey(name)

    override fun read(name: String): String = files[name] ?: content

    override fun write(name: String, content: String) {
        files[name] = content
    }

    override fun delete(name: String) {
        files.remove(name)
    }

    override fun filePermissions(name: String): String = "0600"

    override fun directoryPermissions(): String = "0700"
}
