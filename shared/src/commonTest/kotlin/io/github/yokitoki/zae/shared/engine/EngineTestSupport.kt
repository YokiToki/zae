package io.github.yokitoki.zae.shared.engine

import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.ProfileMetadata
import io.github.yokitoki.zae.shared.domain.RemoteEndpoint
import io.github.yokitoki.zae.shared.domain.TransportProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope

/**
 * Общие заготовки для тестов движка.
 */
internal object EngineTestSupport {

    /**
     * Создаёт профиль.
     *
     * @param full=true — профиль с перехватом трафика (полный туннель).
     */
    fun profile(
        id: String = "profile-1",
        name: String = "Рабочий сервер",
        full: Boolean = false,
    ): Profile = Profile(
        metadata = ProfileMetadata(
            id = ProfileId(id),
            name = name,
            remotes = listOf(RemoteEndpoint("vpn.example.com", 1194, TransportProtocol.UDP)),
            protocol = TransportProtocol.UDP,
            hasRedirectGateway = full,
        ),
    )

    /** Текст конфигурации для передачи ядру. */
    const val CONFIG: String = "client\nremote vpn.example.com 1194\n"
}

/**
 * Движок без фонового опроса: события обрабатываются вызовом `pollOnce()`.
 */
internal fun TestScope.testEngine(
    driver: FakeCoreDriver = FakeCoreDriver(),
): Pair<DefaultTunnelEngine, FakeCoreDriver> {
    val scope: CoroutineScope = this
    val engine = DefaultTunnelEngine(
        driver = driver,
        scope = scope,
        autoPoll = false,
    )
    return engine to driver
}
