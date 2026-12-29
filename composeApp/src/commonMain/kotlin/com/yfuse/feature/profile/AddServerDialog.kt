package com.yfuse.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalCompactForm
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.OverlayOptionRow
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfButtonTone
import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.designsystem.glassButtonLift
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.motionAwareAnimateContentSize
import com.yfuse.core.designsystem.mutedGlassControl
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.validateEmbyServerEndpoint
import com.yfuse.feature.servers.PlexAccountUiState
import com.yfuse.feature.servers.QuickConnectUiState
import com.yfuse.feature.servers.ServerEditorGroup
import com.yfuse.feature.servers.ServerEditorTitle
import com.yfuse.feature.servers.ServerFormInput
import com.yfuse.feature.servers.ServerFormRow
import com.yfuse.feature.servers.ServerProtocolSegment
import com.yfuse.feature.servers.ServerProviderSegment
import com.yfuse.feature.servers.ServersIntent
import com.yfuse.feature.servers.ServersState
import com.yfuse.feature.servers.hasInputSince
import com.yfuse.feature.servers.rememberServerConnectionIntent
import com.yfuse.feature.servers.serverFormOutline
import kotlinx.coroutines.delay
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** Manual server details and credentials, shared by adding, editing and signing in again. */
@Composable
fun AddServerDialog(
    state: ServersState,
    onIntent: (ServersIntent) -> Unit,
    onDismiss: () -> Unit,
) = AddServerDialog(state, onIntent, null, null, null, onDismiss)

@Composable
internal fun AddServerDialog(
    state: ServersState,
    onIntent: (ServersIntent) -> Unit,
    onRoutes: ((SavedServer) -> Unit)?,
    onAdvanced: ((SavedServer) -> Unit)?,
    onTest: ((SavedServer) -> Unit)?,
    onDismiss: () -> Unit,
    account: com.yfuse.core.account.AccountRepository? = null,
) {
    val sendIntent = rememberServerConnectionIntent(state, onIntent)
    val form = state.form
    val uriHandler = LocalUriHandler.current
    val editing = state.editingServerId != null
    val page = editing && !state.reauthenticating
    val saved = state.servers.firstOrNull { it.id == state.editingServerId }
    // Editing credentials must not repeatedly parse the endpoint or keep credentials in a key.
    val endpointValidation =
        remember(form.host, form.port, form.https, form.basePath, form.httpRiskAccepted) {
            validateEmbyServerEndpoint(form.url, form.httpRiskAccepted)
        }
    val validEndpoint =
        remember(form.host, form.port, endpointValidation.allowed) {
            endpointValidation.allowed && form.hasValidAddress
        }
    val quickAvailable = validEndpoint && form.kind != MediaServerKind.Plex
    val hostFocus = remember { FocusRequester() }
    val portFocus = remember { FocusRequester() }
    val pathFocus = remember { FocusRequester() }
    val userFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    // What the form held when it opened: empty to add a server, its saved details to edit one.
    val openedForm = remember(state.editingServerId) { form }
    val holdsInput = form.hasInputSince(openedForm)
    var confirmDiscard by remember { mutableStateOf(false) }
    var chooseProvider by remember(state.editingServerId) { mutableStateOf(false) }
    var chooseProtocol by remember { mutableStateOf(false) }
    // One rule for the button and for the keyboard's 完成, so the keyboard cannot send a form the
    // button would refuse. The name-only shortcut is not open while signing in again: that needs
    // the credentials, so a Plex server offers 重新登录 once a token is in or its account signs in.
    val quick = state.quickConnect
    val authorizing = quick is QuickConnectUiState.AwaitingApproval || quick == QuickConnectUiState.CheckingSupport
    val nameOnly = editing && !state.connectionEdited && !state.reauthenticating
    val canSubmit =
        !authorizing &&
            ((validEndpoint && form.hasCredentials) || nameOnly) &&
            !form.submitting &&
            endpointValidation.allowed &&
            (!editing || form.serverName.isNotBlank())
    val submit = { if (canSubmit && !form.submitting) sendIntent(ServersIntent.Submit) }

    GlassDialog(
        onDismiss = onDismiss,
        scrollable = false,
        adaptFormToIme = true,
        modifier = if (page) Modifier.fillMaxSize() else Modifier,
        windowPadding = if (page) PaddingValues(0.dp) else PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        growFromControl = true,
        // Once anything is entered, closing asks before discarding the form.
        confirmDismiss = {
            if (holdsInput) confirmDiscard = true
            !holdsInput
        },
    ) {
        val palette = LocalPalette.current
        val accent = LocalAccentColors.current
        if (page) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(48.dp)
                        .background(palette.card, AppShapes.pill)
                        .pressableTarget(AppShapes.pill, onClickLabel = "返回") {
                            if (holdsInput) confirmDiscard = true else onDismiss()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(AppIcons.ChevronLeft, null, tint = palette.text, modifier = Modifier.size(22.dp))
                }
                Row(
                    Modifier
                        .weight(1f)
                        .pressableTarget(
                            AppShapes.pill,
                            enabled = !form.submitting,
                            onClickLabel = "选择服务器类型",
                        ) { chooseProvider = !chooseProvider }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(form.kind.name, style = AppTypography.body.strong, color = palette.text)
                    Icon(AppIcons.ChevronDown, null, tint = palette.sub2, modifier = Modifier.size(16.dp))
                }
                ServerFormButton(
                    "保存",
                    submit,
                    Modifier.width(92.dp),
                    primary = true,
                    enabled = canSubmit,
                    loading = form.submitting,
                )
            }
        } else {
            OverlayHeader(
                title =
                    when {
                        state.reauthenticating -> "重新登录"
                        editing -> "编辑服务器"
                        else -> "登录服务器"
                    },
                subtitle = if (state.reauthenticating) "保存的登录已失效，请重新登录" else null,
                onClose = { if (holdsInput) confirmDiscard = true else onDismiss() },
            )
        }

        // The entire panel scrolls when the IME leaves too little space for pinned actions.
        val compact = LocalCompactForm.current
        val fields = rememberScrollState()
        if (!compact && fields.canScrollBackward) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(palette.border))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (compact) Modifier else Modifier.weight(1f, fill = false).verticalScroll(fields))
                .padding(horizontal = if (compact) 12.dp else 0.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!page || chooseProvider) {
                Row(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    MediaServerKind.entries.forEach { provider ->
                        ServerProviderSegment(
                            label = provider.name,
                            kind = provider,
                            selectedKind = form.kind,
                            modifier = Modifier.weight(1f),
                            enabled = !form.submitting,
                        ) {
                            chooseProvider = false
                            if (provider != form.kind) sendIntent(ServersIntent.ProviderChanged(provider))
                        }
                    }
                }
            }
            if (page) {
                ServerEditorGroup {
                    ServerFormInput(
                        "名称",
                        form.serverName,
                        divider = true,
                        capsule = true,
                        enabled = !form.submitting,
                        placeholder = "服务器名称",
                    ) {
                        sendIntent(ServersIntent.ServerNameChanged(it))
                    }
                    ServerFormInput(
                        "备注",
                        form.note,
                        divider = false,
                        capsule = true,
                        enabled = !form.submitting,
                        placeholder = "备注（可选）",
                        nextField = hostFocus,
                    ) {
                        sendIntent(ServersIntent.NoteChanged(it))
                    }
                }
                if (form.serverName.isBlank()) {
                    Text(
                        "请输入服务器显示名称",
                        style = AppTypography.caption.medium,
                        color = palette.error,
                    )
                }
                ServerEditorTitle("服务器地址")
                ServerEditorGroup {
                    ServerFormInput(
                        "主机",
                        form.host,
                        divider = true,
                        capsule = true,
                        enabled = !form.submitting,
                        placeholder = "可粘贴完整地址",
                        keyboardType = KeyboardType.Uri,
                        fieldFocus = hostFocus,
                        nextField = pathFocus,
                    ) { sendIntent(ServersIntent.HostChanged(it)) }
                    ServerFormInput(
                        "路径",
                        form.basePath,
                        divider = true,
                        capsule = true,
                        enabled = !form.submitting,
                        placeholder = "路径（可选）",
                        keyboardType = KeyboardType.Uri,
                        fieldFocus = pathFocus,
                        nextField = portFocus,
                    ) { sendIntent(ServersIntent.BasePathChanged(it)) }
                    ServerFormInput(
                        "端口",
                        form.port,
                        divider = true,
                        capsule = true,
                        enabled = !form.submitting,
                        keyboardType = KeyboardType.Number,
                        fieldFocus = portFocus,
                        nextField =
                            when {
                                authorizing -> null
                                form.kind == MediaServerKind.Plex -> passwordFocus
                                else -> userFocus
                            },
                    ) { sendIntent(ServersIntent.PortChanged(it)) }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 54.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "HTTPS",
                            style = AppTypography.body.medium,
                            color = palette.text,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.Switch(
                            checked = form.https,
                            enabled = !form.submitting,
                            onCheckedChange = { sendIntent(ServersIntent.ProtocolChanged(it)) },
                        )
                    }
                }
                if (!validEndpoint) {
                    Text(
                        endpointValidation.message ?: "请检查服务器地址和端口",
                        style = AppTypography.caption.medium,
                        color = palette.error,
                    )
                }
                if (!authorizing) ServerEditorTitle("登录信息")
            } else {
                ServerFormInput(
                    capsule = true,
                    label = "显示名称",
                    value = form.serverName,
                    placeholder = if (editing) "输入服务器名称" else "留空使用服务器名称",
                    enabled = !form.submitting,
                    divider = false,
                    nextField = hostFocus,
                ) { sendIntent(ServersIntent.ServerNameChanged(it)) }
                if (editing && form.serverName.isBlank()) {
                    Text("请输入服务器显示名称", style = AppTypography.caption.medium, color = palette.error)
                }
                Column {
                    ServerFormInput(
                        capsule = true,
                        label = "服务器地址",
                        value = form.host,
                        placeholder = "media.example.com",
                        enabled = !form.submitting,
                        keyboardType = KeyboardType.Uri,
                        divider = false,
                        fieldFocus = hostFocus,
                        nextField = portFocus,
                        leading = {
                            val scheme = if (form.https) "https://" else "http://"
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier
                                        .pressableTarget(
                                            AppShapes.pill,
                                            enabled = !form.submitting,
                                            onClickLabel = "选择连接协议",
                                        ) { chooseProtocol = true }
                                        .background(accent.container, AppShapes.pill)
                                        .padding(horizontal = 7.dp, vertical = 5.dp),
                            ) {
                                Text(scheme, style = AppTypography.caption.strong, color = palette.text)
                                Icon(AppIcons.ChevronDown, null, tint = palette.text, modifier = Modifier.size(14.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                        },
                    ) { sendIntent(ServersIntent.HostChanged(it)) }
                    val invalid = form.host.isNotBlank() && !validEndpoint
                    Text(
                        when {
                            invalid -> endpointValidation.message ?: "请检查服务器地址和端口"
                            !form.https -> "HTTP 未加密，轻点切换至 HTTPS"
                            else -> "可粘贴完整地址"
                        },
                        style = AppTypography.caption.regular,
                        color = if (invalid) palette.error else palette.sub2,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(0.34f)) {
                        ServerFormInput(
                            capsule = true,
                            label = "端口",
                            value = form.port,
                            enabled = !form.submitting,
                            keyboardType = KeyboardType.Number,
                            divider = false,
                            fieldFocus = portFocus,
                            nextField = pathFocus,
                        ) { sendIntent(ServersIntent.PortChanged(it)) }
                    }
                    Box(Modifier.weight(0.66f)) {
                        ServerFormInput(
                            capsule = true,
                            label = "路径（可空）",
                            value = form.basePath,
                            enabled = !form.submitting,
                            keyboardType = KeyboardType.Uri,
                            divider = false,
                            fieldFocus = pathFocus,
                            nextField =
                                when {
                                    authorizing -> null
                                    form.kind == MediaServerKind.Plex -> passwordFocus
                                    else -> userFocus
                                },
                        ) { sendIntent(ServersIntent.BasePathChanged(it)) }
                    }
                }
            }
            if (!authorizing) {
                ServerFormSection(page) {
                    if (form.kind == MediaServerKind.Plex) {
                        ServerFormRow(label = "Plex 云账号", divider = true) {
                            Column(
                                Modifier.motionAwareAnimateContentSize().contentHandoff(state.plexAccount::class),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PlexAccountStage(state.plexAccount)
                                when (val account = state.plexAccount) {
                                    PlexAccountUiState.Idle,
                                    PlexAccountUiState.Cancelled,
                                    PlexAccountUiState.Expired,
                                    is PlexAccountUiState.Error,
                                    -> {
                                        Text(
                                            when (account) {
                                                PlexAccountUiState.Expired -> "登录码已过期，请重新开始。"
                                                PlexAccountUiState.Cancelled -> "已取消 Plex 账号登录。"
                                                is PlexAccountUiState.Error -> account.message
                                                else -> "使用 plex.tv 账号发现服务器，并保留远程与 Relay 线路。"
                                            },
                                            style = AppTypography.caption.regular,
                                            color =
                                                if (account is PlexAccountUiState.Error) {
                                                    palette.error
                                                } else {
                                                    palette.sub2
                                                },
                                        )
                                        ServerFormButton(
                                            label =
                                                if (account ==
                                                    PlexAccountUiState.Idle
                                                ) {
                                                    "使用 Plex 账号登录"
                                                } else {
                                                    "重新登录"
                                                },
                                            onClick = { sendIntent(ServersIntent.StartPlexAccountSignIn) },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    PlexAccountUiState.Starting,
                                    PlexAccountUiState.LoadingAccount,
                                    PlexAccountUiState.LoadingServers,
                                    PlexAccountUiState.Connecting,
                                    -> {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            OrbProgress(size = 14.dp, color = accent.accent)
                                            Text(
                                                when (account) {
                                                    PlexAccountUiState.Starting -> "正在申请登录码…"
                                                    PlexAccountUiState.LoadingAccount -> "正在读取 Plex Home…"
                                                    PlexAccountUiState.LoadingServers -> "正在发现账号服务器…"
                                                    else -> "正在验证服务器线路…"
                                                },
                                                style = AppTypography.caption.medium,
                                                color = palette.body,
                                            )
                                        }
                                    }
                                    is PlexAccountUiState.AwaitingAuthorization -> {
                                        androidx.compose.foundation.text.selection.SelectionContainer {
                                            Text(
                                                "登录码  ${account.code}",
                                                style = AppTypography.body.strong,
                                                color = palette.text,
                                            )
                                        }
                                        Text(
                                            "在 Plex 页面确认后会自动继续。",
                                            style = AppTypography.caption.regular,
                                            color = palette.sub2,
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ServerFormButton(
                                                label = "打开 Plex 授权页",
                                                onClick = { uriHandler.openUri(account.authUrl) },
                                                modifier = Modifier.weight(1f),
                                            )
                                            ServerFormButton(
                                                label = "取消",
                                                onClick = { sendIntent(ServersIntent.CancelPlexAccountSignIn) },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                    is PlexAccountUiState.SelectingHomeUser -> {
                                        Text(
                                            "选择 Plex Home 用户",
                                            style = AppTypography.caption.strong,
                                            color = palette.text,
                                        )
                                        if (account.users.any { it.pinProtected }) {
                                            ServerFormInput(
                                                capsule = true,
                                                label = "Home PIN（受保护用户）",
                                                value = state.plexHomePin,
                                                divider = false,
                                                password = true,
                                                keyboardType = KeyboardType.Number,
                                            ) { sendIntent(ServersIntent.PlexHomePinChanged(it)) }
                                        }
                                        account.error?.let {
                                            Text(it, style = AppTypography.caption.medium, color = palette.error)
                                        }
                                        account.users.forEach { user ->
                                            PlexChoiceRow(
                                                title = user.name,
                                                subtitle =
                                                    buildString {
                                                        append(if (user.admin) "管理员" else "家庭用户")
                                                        if (user.pinProtected) append(" · 需要 PIN")
                                                    },
                                            ) { sendIntent(ServersIntent.SelectPlexHomeUser(user.id)) }
                                        }
                                    }
                                    is PlexAccountUiState.SelectingServer -> {
                                        Text(
                                            "选择 Plex Media Server",
                                            style = AppTypography.caption.strong,
                                            color = palette.text,
                                        )
                                        account.servers.forEach { server ->
                                            PlexChoiceRow(
                                                title = server.name,
                                                subtitle =
                                                    "${if (server.owned) "自有" else "共享"} · " +
                                                        "${server.routeCount} 条线路",
                                            ) { sendIntent(ServersIntent.SelectPlexCloudServer(server.id)) }
                                        }
                                    }
                                }
                            }
                        }
                        ServerFormInput(
                            capsule = true,
                            label = "手动 Plex Token（备用）",
                            value = form.password,
                            placeholder =
                                when {
                                    state.reauthenticating -> "输入新的 X-Plex-Token"
                                    editing -> "修改连接时重新填写 Token"
                                    else -> "输入 X-Plex-Token"
                                },
                            enabled = !form.submitting,
                            password = true,
                            divider = false,
                            fieldFocus = passwordFocus,
                            onSubmit = submit,
                        ) { sendIntent(ServersIntent.PasswordChanged(it)) }
                    } else {
                        ServerFormInput(
                            capsule = true,
                            label = "用户名",
                            fieldFocus = userFocus,
                            nextField = passwordFocus,
                            value = form.username,
                            placeholder = "输入用户名",
                            enabled = !form.submitting,
                            divider = page,
                            autofillType = ContentType.Username,
                        ) { sendIntent(ServersIntent.UsernameChanged(it)) }
                        ServerFormInput(
                            capsule = true,
                            label = "密码",
                            value = form.password,
                            placeholder =
                                when {
                                    state.reauthenticating -> "输入密码重新登录"
                                    editing -> "输入登录密码；只改名称或备注可留空"
                                    else -> "留空表示无密码"
                                },
                            enabled = !form.submitting,
                            password = true,
                            divider = false,
                            autofillType = ContentType.Password,
                            fieldFocus = passwordFocus,
                            onSubmit = submit,
                            autoFocus = state.reauthenticating,
                        ) { sendIntent(ServersIntent.PasswordChanged(it)) }
                    }
                }
            }
            if (page && !authorizing) {
                ServerFormButton(
                    label = "登录并保存",
                    onClick = { sendIntent(ServersIntent.LoginAndSave) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = true,
                    enabled = canSubmit && form.canSubmit,
                    loading = form.submitting,
                )
            }
            if (account != null) {
                com.yfuse.feature.servers
                    .AccountPasswordControl(account, state, sendIntent)
            }
            if (page && saved != null && onRoutes != null && onAdvanced != null && onTest != null) {
                Spacer(Modifier.height(4.dp))
                ServerEditorGroup {
                    val enabled = !form.submitting && !state.connectionEdited && !authorizing
                    EditorLink("备用线路", (saved.effectiveRoutes.size - 1).toString(), enabled) { onRoutes(saved) }
                    EditorLink("高级设置", "服务器管理", enabled) { onAdvanced(saved) }
                    EditorLink("检测连接", "当前线路", enabled) { onTest(saved) }
                }
                if (state.connectionEdited) {
                    Text(
                        "请先保存连接修改，再管理或检测线路",
                        style = AppTypography.caption.regular,
                        color = palette.sub2,
                    )
                }
            }
            // Place optional actions after the fields so validating a host never displaces the IME target.
            if (quickAvailable && !form.submitting) {
                QuickConnectBlock(
                    quick,
                    authorizing,
                    onStart = { sendIntent(ServersIntent.StartQuickConnect) },
                    onCancel = { sendIntent(ServersIntent.CancelQuickConnect) },
                )
            }
            // Offer any public users already loaded for the current server.
            if (!authorizing && quickAvailable && !form.submitting && state.publicUsers.isNotEmpty()) {
                Row(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.publicUsers
                        .map { it.Name }
                        .filter(String::isNotBlank)
                        .take(4)
                        .forEach { name ->
                            ServerProtocolSegment(
                                outlined = true,
                                label = name,
                                selected = name == form.username,
                                modifier = Modifier.weight(1f),
                                enabled = !form.submitting,
                            ) { sendIntent(ServersIntent.SelectPublicUser(name)) }
                        }
                }
            }
        }

        if (!compact && fields.canScrollForward) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(palette.border))
        }
        if (form.error != null) {
            Text(
                form.error,
                maxLines = 3,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                style = AppTypography.caption.medium,
                color = palette.error,
                // Read out as it appears: with TalkBack on, the spinner stopping was all that said
                // the connection had failed.
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).liveStatus(assertive = true),
            )
        } else if (!authorizing &&
            !form.submitting &&
            !canSubmit &&
            validEndpoint &&
            !nameOnly &&
            !form.hasCredentials
        ) {
            Text(
                if (form.kind == MediaServerKind.Plex) "请登录 Plex 或填写 Token" else "请输入用户名，或使用快速连接",
                style = AppTypography.caption.regular,
                color = palette.sub,
                modifier = Modifier.padding(top = 6.dp).liveStatus(),
            )
        }

        if (!page) {
            ServerFormButton(
                label =
                    when {
                        state.reauthenticating -> "重新登录"
                        editing -> "保存修改"
                        else -> "登录"
                    },
                onClick = submit,
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                primary = true,
                enabled = canSubmit,
                loading = form.submitting,
            )
        }

        // Opened from inside the form, so it belongs to this dialog rather than to its owner.
        if (chooseProtocol) {
            GlassDialog(onDismiss = { chooseProtocol = false }, dimBackground = true) {
                OverlayHeader(title = "连接协议", onClose = { chooseProtocol = false })
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (secure in listOf(true, false)) {
                        OverlayOptionRow(
                            label = if (secure) "HTTPS" else "HTTP",
                            description = if (secure) "加密连接" else "未加密，仅在可信网络中使用",
                            selected = form.https == secure,
                            onClick =
                                overlayAction {
                                    chooseProtocol = false
                                    if (form.https != secure) sendIntent(ServersIntent.ProtocolChanged(secure))
                                },
                        )
                    }
                }
            }
        }
        if (confirmDiscard) {
            ConfirmDialog(
                title = "放弃更改？",
                message = if (editing) "对这台服务器的修改还没有保存。" else "已填写的服务器信息还没有保存。",
                confirmLabel = "放弃",
                dismissLabel = "继续编辑",
                destructive = true,
                emphasizeDismiss = true,
                onConfirm = {
                    confirmDiscard = false
                    onDismiss()
                },
                onDismiss = { confirmDiscard = false },
            )
        }
    }
}

@Composable
private fun PlexChoiceRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .pressableTarget(AppShapes.control, role = Role.Button, onClick = onClick)
            .shadow(glassButtonLift(palette), AppShapes.control)
            .mutedGlassControl(AppShapes.control, palette.card2, border = null)
            .serverFormOutline(AppShapes.control)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                style = AppTypography.caption.regular,
                color = palette.sub2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(AppIcons.ChevronRight, null, tint = palette.sub2, modifier = Modifier.size(13.dp))
    }
}

/**
 * A group of rows on the dialog's own glass.
 *
 * This used to wrap the rows in a `flatGlass` card, which put a second sheet of glass on top of
 * the panel's — the two sampled the same page and the inner one only ever read as a grey box
 * that flattened the refraction the material exists for. The rows separate themselves with a
 * hairline now, and the panel stays the one surface.
 */
@Composable
private fun EditorLink(
    label: String,
    detail: String,
    enabled: Boolean,
    action: () -> Unit,
) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(
                min = 54.dp,
            ).pressableTarget(AppShapes.control, enabled = enabled, onClick = action)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = AppTypography.body.medium,
            color = if (enabled) palette.text else palette.sub2,
            modifier = Modifier.weight(1f),
        )
        Text(detail, style = AppTypography.caption.regular, color = palette.sub2)
        Icon(AppIcons.ChevronRight, null, tint = palette.sub2, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ServerFormSection(
    page: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (page) {
        ServerEditorGroup(content)
        return
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        content = content,
    )
}

@Composable
private fun ServerFormButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    YfButton(
        label = label,
        onClick = onClick,
        modifier = if (primary) modifier else modifier.serverFormOutline(AppShapes.control),
        // The spinner retains the action's identity while pressable blocks repeat submissions.
        enabled = enabled || loading,
        loading = loading,
        tone = if (primary) YfButtonTone.Primary else YfButtonTone.Secondary,
    )
}

@Composable
private fun QuickConnectBlock(
    status: QuickConnectUiState,
    authorizing: Boolean,
    onStart: () -> Unit,
    onCancel: () -> Unit,
) {
    val palette = LocalPalette.current
    val note =
        when (status) {
            QuickConnectUiState.CheckingSupport -> "正在检查服务器是否支持快速连接…"
            is QuickConnectUiState.AwaitingApproval -> {
                val seconds by produceState(0L, status.expiresAtEpochMs) {
                    do {
                        value =
                            ((status.expiresAtEpochMs - System.currentTimeMillis() + 999L) / 1000L).coerceAtLeast(0L)
                        if (value > 0) delay(1000L)
                    } while (value > 0)
                }
                "在已登录的设备上确认此代码 · $seconds 秒"
            }
            QuickConnectUiState.Expired -> "授权码已过期，可以重新获取或用账号登录"
            is QuickConnectUiState.Unsupported -> "当前服务器不支持快速连接，请使用账号登录"
            is QuickConnectUiState.Error -> status.message
            QuickConnectUiState.Idle, QuickConnectUiState.Cancelled -> null
        }
    if (status is QuickConnectUiState.AwaitingApproval) {
        Text(status.code, style = AppTypography.section.strong, color = palette.text, modifier = Modifier.liveStatus())
    }
    if (note != null) {
        Text(
            note,
            style = AppTypography.caption.medium,
            color = if (status is QuickConnectUiState.Error) palette.error else palette.sub2,
            maxLines = 3,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
    if (status !is QuickConnectUiState.Unsupported) {
        ServerFormButton(
            label = if (authorizing) "取消快速连接" else "使用快速连接",
            onClick = if (authorizing) onCancel else onStart,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
