package io.github.yokitoki.zae.shared.app

import io.github.yokitoki.zae.shared.db.SqlDelightAppSettingsStore
import io.github.yokitoki.zae.shared.db.SqlDelightPairedDeviceStore
import io.github.yokitoki.zae.shared.db.SqlDelightProfileMetadataStore
import io.github.yokitoki.zae.shared.db.ZaeDatabase
import io.github.yokitoki.zae.shared.engine.CoreDriver
import io.github.yokitoki.zae.shared.engine.DefaultTunnelEngine
import io.github.yokitoki.zae.shared.ovpn.ProfileImporter
import io.github.yokitoki.zae.shared.ovpn.ProfileStorage
import io.github.yokitoki.zae.shared.pairing.DeviceRevocationChecker
import io.github.yokitoki.zae.shared.ui.state.AppSettingsStateHolder
import io.github.yokitoki.zae.shared.ui.state.ConnectionStateHolder
import io.github.yokitoki.zae.shared.ui.state.PairingStateHolder
import io.github.yokitoki.zae.shared.ui.state.ProfilesStateHolder
import kotlinx.coroutines.CoroutineScope

/**
 * Сборка общего кода приложения.
 *
 * Контейнер связывает хранилище профилей, базу метаданных и ядро туннелей
 * в один граф зависимостей. Платформенные модули создают контейнер и
 * передают его экранам: правил разбора профилей, переходов состояний и
 * работы с секретами в платформенном коде нет.
 *
 * @param storage хранилище файлов профилей.
 * @param database база метаданных.
 * @param driver драйвер ядра: JNI на Android TV, IPC на macOS.
 * @param scope область корутин приложения.
 */
class ZaeAppContainer(
    storage: ProfileStorage,
    database: ZaeDatabase,
    driver: CoreDriver,
    scope: CoroutineScope,
) {

    /** Хранилище метаданных профилей. */
    val metadataStore = SqlDelightProfileMetadataStore(database)

    /** Операции над профилями. */
    val importer = ProfileImporter(storage, metadataStore)

    /** Движок туннелей. */
    val engine = DefaultTunnelEngine(driver = driver, scope = scope)

    /** Состояние экрана профилей. */
    val profilesHolder = ProfilesStateHolder(
        importer = importer,
        metadataStore = metadataStore,
        scope = scope,
    )

    /** Состояние экрана соединения. */
    val connectionHolder = ConnectionStateHolder(
        engine = engine,
        storage = storage,
        scope = scope,
    )

    /**
     * Хранилище сопряжённых устройств.
     *
     * Секретов здесь нет: только отпечаток устройства, имя и время
     * сопряжения.
     */
    val pairedDeviceStore = SqlDelightPairedDeviceStore(database)

    /** Состояние экрана сопряжения. */
    val pairingHolder = PairingStateHolder(
        store = pairedDeviceStore,
        revocationChecker = DeviceRevocationChecker(pairedDeviceStore),
        scope = scope,
    )

    /**
     * Состояние настроек приложения.
     */
    val settingsHolder = AppSettingsStateHolder(
        store = SqlDelightAppSettingsStore(database),
        scope = scope,
    )

    init {
        // Первичная загрузка: список профилей и состояние возможных
        // туннелей, оставшихся от прошлого запуска.
        profilesHolder.refresh()
        connectionHolder.restoreState()
        pairingHolder.refresh()
    }
}
