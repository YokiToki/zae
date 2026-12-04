package io.github.yokitoki.zae.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.unit.dp
import io.github.yokitoki.zae.shared.design.components.ConnectButton
import io.github.yokitoki.zae.shared.design.components.ConnectionRow
import io.github.yokitoki.zae.shared.design.components.Ipv6Toggle
import io.github.yokitoki.zae.shared.design.components.ZaeIconImage
import io.github.yokitoki.zae.shared.design.components.ZaeIcons
import io.github.yokitoki.zae.shared.design.components.StateIndicator
import io.github.yokitoki.zae.shared.design.components.StatusRow
import io.github.yokitoki.zae.shared.design.components.trafficUnits
import io.github.yokitoki.zae.shared.design.zaeTokens
import io.github.yokitoki.zae.shared.domain.Profile
import io.github.yokitoki.zae.shared.domain.ProfileId
import io.github.yokitoki.zae.shared.domain.TunnelState
import io.github.yokitoki.zae.shared.domain.TunnelType
import io.github.yokitoki.zae.shared.engine.SessionId
import io.github.yokitoki.zae.shared.engine.TunnelSession
import io.github.yokitoki.zae.shared.ovpn.OvpnFileReadFailure
import io.github.yokitoki.zae.shared.resources.Res
import io.github.yokitoki.zae.shared.resources.delete_confirm_action
import io.github.yokitoki.zae.shared.resources.delete_confirm_text
import io.github.yokitoki.zae.shared.resources.delete_confirm_text_active
import io.github.yokitoki.zae.shared.resources.delete_confirm_title
import io.github.yokitoki.zae.shared.resources.import_file_not_a_file
import io.github.yokitoki.zae.shared.resources.import_file_not_found
import io.github.yokitoki.zae.shared.resources.import_file_too_large
import io.github.yokitoki.zae.shared.resources.import_file_unreadable
import io.github.yokitoki.zae.shared.resources.import_file_wrong_extension
import io.github.yokitoki.zae.shared.resources.icon_description_delete
import io.github.yokitoki.zae.shared.resources.icon_description_refresh
import io.github.yokitoki.zae.shared.resources.import_profile_drop_hint
import io.github.yokitoki.zae.shared.resources.import_profile_failed
import io.github.yokitoki.zae.shared.resources.import_profile_hint
import io.github.yokitoki.zae.shared.resources.pairing_open_action
import io.github.yokitoki.zae.shared.resources.pairing_title
import org.jetbrains.compose.resources.stringResource

/**
 * Настольный экран ZAE для macOS.
 *
 * Экран собран в модуле `:desktopApp` поверх общих компонентов `:shared`:
 * общий домашний экран показывает один активный туннель, а на macOS
 * туннелей может быть несколько — один полный и несколько раздельных.
 *
 * Раскладка рассчитана на мышь и клавиатуру: компактные отступы, подсказки
 * при наведении и сочетания клавиш.
 *
 * Панели действий с текстовыми подписями здесь нет: все действия
 * приложения собраны в шапке окна значками, а экран показывает состояние
 * и список профилей.
 *
 * @param controller контроллер настольного интерфейса.
 * @param onOpenTunnels переход к экрану туннелей.
 * @param onRefresh обновление списка профилей.
 * @param onImportFile действие импорта выбранного файла: вызывается с
 *   путём к файлу, перетащенному в окно.
 */
@Composable
fun DesktopZaeScreen(
    controller: DesktopAppController,
    onOpenTunnels: () -> Unit,
    onRefresh: () -> Unit,
    onImportFile: (java.io.File) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = zaeTokens()

    val sessions by controller.sessions.collectAsState()
    val profilesState by controller.profilesState.collectAsState()
    val uiState by controller.uiState.collectAsState()
    val errorMessage by controller.errorMessage.collectAsState()

    val importError by controller.importError.collectAsState()

    val activeSession = controller.activeSession(sessions, uiState)

    // Конфигурация, удаление которой подтверждается пользователем;
    // `null` — окно подтверждения закрыто.
    var deletingProfile by remember { mutableStateOf<Profile?>(null) }
    val activeProfile = controller.activeProfile(sessions, uiState, profilesState)

    // Выбор пользователя приводится в соответствие со списком сессий:
    // после отключения активным становится первый работающий туннель.
    LaunchedEffect(sessions) {
        controller.syncSelection(sessions)
    }

    // Перетащенный файл импортируется без диалога: это самый быстрый
    // путь для пользователя, у которого конфигурация уже лежит на диске.
    val dropTarget = Modifier.dragAndDropTarget(
        shouldStartDragAndDrop = { event -> event.dropsProfileFile() },
        target = object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val file = event.firstDroppedFile() ?: return false
                onImportFile(file)
                return true
            }
        },
    )

    // Узкая колонка: окно на macOS узкое, поэтому разделы идут друг под
    // другом. Список туннелей вынесен на отдельный экран — в колонке он
    // не нужен, пока туннель один.
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.colors.background)
            .padding(tokens.spacing.medium)
            .then(dropTarget),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(tokens.spacing.medium),
        ) {
            DesktopDetailsColumn(
                session = activeSession,
                profile = activeProfile,
                onToggleConnection = controller::toggleConnection,
                onDelete = { activeProfile?.let { deletingProfile = it } },
            )

            DesktopTunnelsLink(
                onClick = onOpenTunnels,
            )

            DesktopProfilesColumn(
                profiles = profilesState.profiles,
                sessions = sessions,
                selectedProfileId = uiState.selectedProfileId,
                onSelectProfile = controller::selectProfile,
                onConnect = controller::connect,
                onDelete = { profile -> deletingProfile = profile },
                onIpv6AllowedChange = controller::setIpv6Allowed,
                onRefresh = onRefresh,
            )
        }

        importError?.let { reason ->
            Text(
                text = stringResource(Res.string.import_profile_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.danger,
            )
            Text(
                text = stringResource(reason.messageResource()),
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.danger,
            )
        }

        profilesState.errorMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.danger,
            )
        }

        errorMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.danger,
            )
        }
    }

    val profile = deletingProfile
    if (profile != null) {
        val active = sessions.any { it.profileId == profile.id && it.state.isActive }
        DesktopConfirmDialog(
            title = stringResource(Res.string.delete_confirm_title),
            text = stringResource(
                if (active) {
                    Res.string.delete_confirm_text_active
                } else {
                    Res.string.delete_confirm_text
                },
                profile.name,
            ),
            confirmLabel = stringResource(Res.string.delete_confirm_action),
            onConfirm = {
                controller.deleteProfile(profile.id)
                deletingProfile = null
            },
            onDismiss = { deletingProfile = null },
        )
    }
}

/**
 * Признак того, что перетаскивают файл конфигурации.
 *
 * Интерес к перетаскиванию заявляется только для файлов: посторонний
 * объект окно принимать не должно.
 *
 * @return `true`, если перетаскивают файл конфигурации.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.dropsProfileFile(): Boolean {
    val data = dragData()
    return data is DragData.FilesList
}

/**
 * Первый перетащенный файл конфигурации.
 *
 * Перетаскивание может принести и посторонний объект — например, текст
 * или картинку: такой объект игнорируется, а не считается файлом.
 *
 * @return файл конфигурации либо `null`, если перетащено нечто другое.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.firstDroppedFile(): java.io.File? {
    val data = dragData()
    if (data !is DragData.FilesList) {
        return null
    }
    return DesktopDroppedProfile.firstFile(data.readFiles())
}

/**
 * Текст причины отказа импорта с диска.
 *
 * @return ресурс с пояснением, почему файл не импортирован.
 */
private fun OvpnFileReadFailure.messageResource() = when (this) {
    OvpnFileReadFailure.NOT_FOUND -> Res.string.import_file_not_found
    OvpnFileReadFailure.NOT_A_FILE -> Res.string.import_file_not_a_file
    OvpnFileReadFailure.NOT_A_PROFILE_EXTENSION -> Res.string.import_file_wrong_extension
    OvpnFileReadFailure.TOO_LARGE -> Res.string.import_file_too_large
    OvpnFileReadFailure.UNREADABLE -> Res.string.import_file_unreadable
}

/**
 * Переход к экрану туннелей.
 *
 * Туннели вынесены на отдельный экран: пока туннель один, список на
 * главном экране только занимает место, а на macOS их может быть два.
 * Переход показан значком с подписью: это единственное место в колонке,
 * где действие ведёт на другой экран, поэтому его стоит назвать.
 *
 * @param onClick переход к экрану туннелей.
 */
@Composable
internal fun DesktopTunnelsLink(
    onClick: () -> Unit,
) {
    val tokens = zaeTokens()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, RoundedCornerShape(tokens.radii.medium))
            .border(1.dp, tokens.colors.border, RoundedCornerShape(tokens.radii.medium))
            .clickable(onClick = onClick)
            .padding(horizontal = tokens.spacing.medium, vertical = tokens.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small),
    ) {
        ZaeIconImage(
            icon = ZaeIcons.TUNNELS,
            modifier = Modifier.size(20.dp),
            tint = tokens.colors.primary,
        )

        Text(
            text = DesktopStrings.sectionTunnels(),
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.onSurface,
        )
    }
}

/**
 * Список профилей: из них запускаются новые туннели.
 *
 * Заголовок списка несёт кнопку обновления: профили добавляются импортом
 * с диска, и список нужно обновлять, чтобы новый профиль появился сразу.
 *
 * @param profiles профили.
 * @param sessions сессии туннелей.
 * @param selectedProfileId выбранный профиль.
 * @param onSelectProfile выбор профиля.
 * @param onConnect подключение профиля.
 * @param onDelete удаление профиля.
 * @param onIpv6AllowedChange переключение IPv6 для раздельного туннеля.
 * @param onRefresh обновление списка профилей.
 */
@Composable
internal fun DesktopProfilesColumn(
    profiles: List<Profile>,
    sessions: List<TunnelSession>,
    selectedProfileId: ProfileId?,
    onSelectProfile: (ProfileId?) -> Unit,
    onConnect: (Profile) -> Unit,
    onDelete: (Profile) -> Unit,
    onIpv6AllowedChange: (ProfileId, Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    val tokens = zaeTokens()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitle(DesktopStrings.sectionProfiles())

            Spacer(modifier = Modifier.weight(1f))

            DesktopIconButton(
                icon = ZaeIcons.REFRESH,
                label = stringResource(Res.string.icon_description_refresh),
                onClick = onRefresh,
                tint = tokens.colors.muted,
            )
        }

        if (profiles.isEmpty()) {
            EmptyHint(DesktopStrings.emptyProfiles())
            // Перетаскивание — самый быстрый путь импорта, поэтому пустой
            // список подсказывает его явно.
            EmptyHint(stringResource(Res.string.import_profile_drop_hint))
        }

        profiles.forEach { profile ->
            val session = sessions.firstOrNull { it.profileId == profile.id }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(tokens.spacing.extraSmall),
            ) {
                ProfileRow(
                    profile = profile,
                    session = session,
                    selected = profile.id == selectedProfileId,
                    onSelect = { onSelectProfile(profile.id) },
                    onConnect = { onConnect(profile) },
                    onDelete = { onDelete(profile) },
                )

                // Переключатель IPv6 есть только у раздельного туннеля:
                // в полном туннеле IPv6 блокируется политикой.
                Ipv6Toggle(
                    tunnelType = profile.tunnelType,
                    allowed = profile.metadata.ipv6Allowed,
                    onAllowedChange = { allowed ->
                        onIpv6AllowedChange(profile.id, allowed)
                    },
                )
            }
        }
    }
}

/**
 * Строка профиля.
 */
@Composable
private fun ProfileRow(
    profile: Profile,
    session: TunnelSession?,
    selected: Boolean,
    onSelect: () -> Unit,
    onConnect: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = zaeTokens()
    val shape = RoundedCornerShape(tokens.radii.medium)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, shape)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) tokens.colors.primary else tokens.colors.border,
                shape = shape,
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = tokens.spacing.medium, vertical = tokens.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.small),
    ) {
        StateIndicator(state = session?.state ?: TunnelState.IDLE)

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = profile.name,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.onSurface,
                maxLines = 1,
            )
            Text(
                text = profile.metadata.remotes.firstOrNull()?.let { "${it.host}:${it.port}" } ?: "—",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.colors.muted,
                maxLines = 1,
            )
        }

        TunnelTypeLabel(fullTunnel = profile.tunnelType == TunnelType.FULL)

        TooltipButton(
            text = DesktopStrings.connect(),
            tooltip = DesktopStrings.tooltipProfileConnect(),
            onClick = onConnect,
        )

        // Удаление конфигурации требует подтверждения: профиль нельзя
        // восстановить, а по нему может идти подключение.
        DesktopIconButton(
            icon = ZaeIcons.DELETE,
            label = stringResource(Res.string.icon_description_delete),
            onClick = onDelete,
            tint = tokens.colors.muted,
        )
    }
}

/**
 * Панель подробностей активного туннеля.
 */
@Composable
private fun DesktopDetailsColumn(
    session: TunnelSession?,
    profile: Profile?,
    onToggleConnection: () -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = zaeTokens()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(tokens.colors.surface, RoundedCornerShape(tokens.radii.medium))
            .padding(tokens.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(tokens.spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Строка подключения: общий компонент обеих платформ. В ней
        // собраны состояние, имя профиля и время соединения.
        ConnectionRow(
            state = session?.state ?: TunnelState.IDLE,
            profileName = profile?.name.orEmpty(),
            connectedSeconds = session?.stats?.connectedSeconds ?: 0,
            onAction = onToggleConnection,
            onDelete = if (profile != null) onDelete else null,
        )

        ConnectButton(
            state = session?.state ?: TunnelState.IDLE,
            enabled = profile != null,
            onClick = onToggleConnection,
        )

        if (session != null) {
            StatusRow(
                state = session.state,
                stats = session.stats,
                modifier = Modifier.fillMaxWidth(),
            )

            DetailLine(
                label = DesktopStrings.diagnosticsInterface(),
                value = session.tunnelInterface ?: "—",
            )
            DetailLine(
                label = DesktopStrings.diagnosticsMtu(),
                value = session.tunnelMtu?.toString() ?: "—",
            )
            DetailLine(
                label = DesktopStrings.diagnosticsDns(),
                value = session.tunnelDnsServers.joinToString(", ").ifEmpty { "—" },
            )
        } else {
            EmptyHint(DesktopStrings.emptyTunnels())
        }
    }
}

/**
 * Строка «параметр — значение» в панели подробностей.
 */
@Composable
private fun DetailLine(label: String, value: String) {
    val tokens = zaeTokens()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.colors.muted,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.colors.onSurface,
        )
    }
}

/**
 * Заголовок раздела.
 */
@Composable
internal fun SectionTitle(text: String) {
    val tokens = zaeTokens()
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = tokens.colors.muted,
    )
}

/**
 * Подсказка пустого списка.
 */
@Composable
internal fun EmptyHint(text: String) {
    val tokens = zaeTokens()
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = tokens.colors.muted,
    )
}

/**
 * Метка типа туннеля.
 */
@Composable
private fun TunnelTypeLabel(fullTunnel: Boolean) {
    val tokens = zaeTokens()
    Text(
        text = if (fullTunnel) {
            DesktopStrings.labelFullTunnel()
        } else {
            DesktopStrings.labelSplitTunnel()
        },
        style = MaterialTheme.typography.labelSmall,
        color = tokens.colors.primary,
        modifier = Modifier
            .background(tokens.colors.accentSoft, RoundedCornerShape(tokens.radii.full))
            .padding(horizontal = tokens.spacing.small, vertical = 1.dp),
    )
}

/**
 * Кнопка с подсказкой при наведении.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TooltipButton(
    text: String,
    tooltip: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip {
                Text(
                    text = tooltip,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        state = rememberTooltipState(),
    ) {
        TextButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 28.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
