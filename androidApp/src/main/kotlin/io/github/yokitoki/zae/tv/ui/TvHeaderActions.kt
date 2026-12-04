package io.github.yokitoki.zae.tv.ui

import io.github.yokitoki.zae.shared.design.components.ZaeIcon
import io.github.yokitoki.zae.shared.design.components.ZaeIcons
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.icon_description_back
import io.github.yokitoki.zae.shared.resources.icon_description_configs
import io.github.yokitoki.zae.shared.resources.icon_description_pairing
import io.github.yokitoki.zae.shared.resources.icon_description_settings
import io.github.yokitoki.zae.tv.navigation.TvDestination
import org.jetbrains.compose.resources.StringResource

/**
 * Действие шапки Android TV.
 *
 * Действия вынесены в данные, а не в код разметки: состав шапки зависит
 * от текущего экрана, и его нужно проверять без запуска интерфейса.
 *
 * @property icon значок действия.
 * @property label описание действия для программ экранного доступа.
 */
internal enum class TvHeaderAction(
    val icon: ZaeIcon,
    val label: StringResource,
) {
    /** Переход к списку конфигураций. */
    CONFIGS(ZaeIcons.CONFIGS, Res.string.icon_description_configs),

    /** Переход к сопряжению с другим устройством. */
    PAIRING(ZaeIcons.PAIRING, Res.string.icon_description_pairing),

    /** Переход к настройкам. */
    SETTINGS(ZaeIcons.SETTINGS, Res.string.icon_description_settings),

    /** Возврат назад. */
    BACK(ZaeIcons.BACK, Res.string.icon_description_back),
}

/**
 * Состав действий шапки для текущего экрана.
 *
 * На корневом экране показываются переходы к конфигурациям, сопряжению и
 * настройкам. На вложенном экране вместо них — возврат: на телевизоре
 * пользователь может не знать про аппаратную кнопку «Назад».
 *
 * @param current текущий экран.
 * @return список действий в порядке показа.
 */
internal fun tvHeaderActions(current: TvDestination): List<TvHeaderAction> =
    if (current is TvDestination.Root) {
        listOf(
            TvHeaderAction.CONFIGS,
            TvHeaderAction.PAIRING,
            TvHeaderAction.SETTINGS,
        )
    } else {
        listOf(TvHeaderAction.BACK)
    }
