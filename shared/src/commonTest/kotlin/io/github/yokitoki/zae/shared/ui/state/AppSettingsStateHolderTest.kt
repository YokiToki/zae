package io.github.yokitoki.zae.shared.ui.state

import io.github.yokitoki.zae.shared.settings.AppSettings
import io.github.yokitoki.zae.shared.settings.AppSettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Проверки state holder настроек приложения.
 *
 * Проверяется, что настройки читаются при запуске, сохраняются при
 * изменении и переживают перезапуск приложения.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AppSettingsStateHolderTest {

    @Test
    fun `настройки по умолчанию загружаются из хранилища`() = runTest {
        val store = FakeSettingsStore(
            AppSettings(killSwitch = false, autoConnect = true),
        )
        val holder = AppSettingsStateHolder(store, this)
        advanceUntilIdle()

        assertFalse(holder.settings.value.killSwitch)
        assertTrue(holder.settings.value.autoConnect)
    }

    @Test
    fun `выключение kill switch сохраняется`() = runTest {
        val store = FakeSettingsStore(AppSettings())
        val holder = AppSettingsStateHolder(store, this)
        advanceUntilIdle()

        holder.setKillSwitch(false)
        advanceUntilIdle()

        assertFalse(holder.settings.value.killSwitch)
        assertFalse(store.saved.killSwitch)
    }

    @Test
    fun `включение автоподключения сохраняется`() = runTest {
        val store = FakeSettingsStore(AppSettings())
        val holder = AppSettingsStateHolder(store, this)
        advanceUntilIdle()

        holder.setAutoConnect(true)
        advanceUntilIdle()

        assertTrue(holder.settings.value.autoConnect)
        assertTrue(store.saved.autoConnect)
    }

    @Test
    fun `настройки не меняются при перечитывании из хранилища`() = runTest {
        val store = FakeSettingsStore(AppSettings(killSwitch = true))
        val holder = AppSettingsStateHolder(store, this)
        advanceUntilIdle()

        holder.setKillSwitch(false)
        advanceUntilIdle()
        holder.refresh()
        advanceUntilIdle()

        assertFalse(holder.settings.value.killSwitch)
    }

    /**
     * Хранилище настроек в памяти.
     */
    private class FakeSettingsStore(
        initial: AppSettings,
    ) : AppSettingsStore {

        /** Последние сохранённые настройки. */
        var saved: AppSettings = initial

        override fun load(): AppSettings = saved

        override fun save(settings: AppSettings) {
            saved = settings
        }
    }
}
