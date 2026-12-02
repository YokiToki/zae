package io.github.yokitoki.zae.shared.pairing

import io.github.yokitoki.zae.shared.crypto.Sha256
import io.github.yokitoki.zae.shared.engine.CoreDriver
import io.github.yokitoki.zae.shared.engine.CoreEvent
import io.github.yokitoki.zae.shared.engine.TunnelStats
import io.github.yokitoki.zae.shared.engine.DefaultTunnelEngine
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.ovpn.ImportResult
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Проверки импорта полученного профиля через общий конвейер.
 *
 * Профиль, пришедший по защищённому каналу, проходит тот же путь, что и
 * профиль с диска: разбор метаданных, allowlist директив и запись в
 * приватный каталог. Только после этого он может быть подключён.
 */
class ImportedProfileConnectTest {

    private val config = """
        client
        dev tun
        proto udp
        remote vpn.example.com 1194
        auth-user-pass
        cipher AES-256-GCM
    """.trimIndent()

    @Test
    fun `импортированный профиль появляется в списке и может быть подключён`() = runTest {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        receiver.begin("device-sender")
        for (message in ProfileSender.prepare(
            content = config.toByteArray(),
            sha256 = Sha256.hash(config.toByteArray()),
            name = "Рабочий.ovpn",
        )) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }
        val result = receiver.finish()

        val success = assertIs<ImportResult.Success>(result)
        val profile = success.profile

        // Профиль появился в списке.
        assertEquals(1, metadataStore.all().size)
        assertEquals("Рабочий", profile.metadata.name)
        assertEquals("vpn.example.com", profile.metadata.remotes.first().host)
        assertTrue(profile.metadata.requiresAuth)

        // Файл записан в приватный каталог и доступен для чтения.
        val stored = storage.read(profile.metadata.configFileName!!)
        assertTrue(stored.contains("remote vpn.example.com 1194"))

        // Профиль можно подключить: конвейер не оставил его в непригодном
        // состоянии.
        val driver = RecordingDriver()
        val engine = DefaultTunnelEngine(driver = driver, scope = this, autoPoll = false)
        val sessionId = engine.connect(profile, stored)

        assertTrue(sessionId.value.isNotEmpty())
        assertTrue(driver.configs.any { it.contains("remote vpn.example.com 1194") })
    }

    @Test
    fun `профиль без удалённого сервера не принимается конвейером`() {
        val storage = MemoryProfileStorage()
        val metadataStore = MemoryMetadataStore()
        val receiver = ProfileReceiver(
            importer = ProfileImporter(storage, metadataStore),
            revocationChecker = DeviceRevocationChecker(InMemoryPairedDeviceStore()),
        )

        val broken = "client\ndev tun\n"
        receiver.begin("device-sender")
        for (message in ProfileSender.prepare(
            content = broken.toByteArray(),
            sha256 = Sha256.hash(broken.toByteArray()),
            name = "broken.ovpn",
        )) {
            if (ProfileTransferFormat.isEnd(message)) break
            receiver.accept(message)
        }

        assertFailsWithProfileRejected { receiver.finish() }
        assertTrue(metadataStore.all().isEmpty())
    }

    private fun assertFailsWithProfileRejected(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Ожидался отказ импорта")
        } catch (error: PairingError.ProfileRejected) {
            assertTrue(error.message!!.isNotEmpty())
        }
    }
}

/**
 * Драйвер ядра, записывающий переданные конфигурации.
 */
private class RecordingDriver : CoreDriver {

    /** Конфигурации, переданные ядру. */
    val configs = mutableListOf<String>()

    private var counter = 0

    override fun createSession(profileId: String, config: String, maxAuthAttempts: Int): String {
        configs += config
        return "session-${++counter}"
    }

    override fun stopSession(sessionId: String) = Unit

    override fun provideCredentials(sessionId: String, username: String, password: String) = Unit

    override fun provideChallengeResponse(sessionId: String, response: String) = Unit

    override fun cancelAuth(sessionId: String) = Unit

    override fun pollEvents(sessionId: String): List<CoreEvent> = emptyList()

    override fun droppedEvents(sessionId: String): Long = 0

    override fun sessionState(sessionId: String): TunnelState = TunnelState.CONNECTING

    override fun sessionStats(sessionId: String): TunnelStats = TunnelStats.ZERO

    override fun activeSessionIds(): List<String> = emptyList()

    override fun sessionProfileId(sessionId: String): String? = null
}
