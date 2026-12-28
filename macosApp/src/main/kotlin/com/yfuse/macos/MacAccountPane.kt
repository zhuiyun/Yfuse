package com.yfuse.macos

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Brand
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfButtonTone
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.designsystem.YfInlineLinkButton
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.pressable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

private val AvatarColors =
    listOf(
        Color(0xFF3D64C9),
        Color(0xFF4FB56A),
        Color(0xFFD58A3A),
        Color(0xFFC9584A),
        Color(0xFF6B5CE7),
        Color(0xFF2B9EB3),
        Color(0xFFE06D94),
        Color(0xFF5D7B93),
    )

private val SessionDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

@Composable
internal fun AccountPane(app: MacController) {
    val scroll = rememberScrollState()
    var explain by remember { mutableStateOf(false) }
    val palette = LocalPalette.current
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(end = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (val current = app.accountState) {
                MacAccountState.Restoring -> {
                    SettingsCard {
                        Row(
                            Modifier.fillMaxWidth().padding(20.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(AppIcons.Lock, null, tint = palette.sub, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text("正在安全恢复 Yfuse 账号…", style = AppTypography.body.medium, color = palette.sub)
                        }
                    }
                }

                is MacAccountState.RestoreFailed -> {
                    SettingsCard {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("暂时无法恢复账号", style = AppTypography.section.strong, color = palette.text)
                            Text(current.message, style = AppTypography.caption.regular, color = palette.sub)
                            YfButton(
                                label = "重试恢复",
                                onClick = app::restoreAccount,
                                enabled = !app.accountBusy,
                            )
                        }
                    }
                }

                MacAccountState.SignedOut -> {
                    SignedOutMacAccountCard(app)
                }

                is MacAccountState.SignedIn -> {
                    SignedInMacAccountCards(app, current)
                }
            }

            SettingsCard {
                SettingRow("加密说明", "AES-256-GCM，密钥只在本机参与解锁", true, { explain = true },
                    AppIcons.Lock, com.yfuse.core.designsystem.SettingTint.account)
            }
            if (explain) {
                com.yfuse.core.designsystem.GlassDialog(onDismiss = { explain = false }) {
                    com.yfuse.core.designsystem.OverlayHeader("加密说明", onClose = { explain = false })
                    Text("媒体服务器地址、登录授权和片单在上传前由设备加密。手机和 Mac 可以使用同一 Yfuse 账号恢复这些资料。")
                    Text("原始服务器密码不会上传或回填。若服务器已撤销授权，请在仍能播放的设备上重新同步，或登录这台服务器。",
                        style = AppTypography.body.regular, color = palette.sub)
                }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
private fun SignedOutMacAccountCard(app: MacController) {
    val palette = LocalPalette.current
    var registerMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var nickname by remember { mutableStateOf("") }
    var avatarId by remember { mutableStateOf(0) }
    var inviteCode by remember { mutableStateOf("") }

    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                if (registerMode) "创建 Yfuse 账号" else "登录 Yfuse 账号",
                style = AppTypography.section.strong,
                color = palette.text,
            )
            Text(
                "登录后可与手机端加密同步 Emby / Jellyfin 服务器、片单与观影记录。",
                style = AppTypography.caption.regular,
                color = palette.sub2,
            )
            YfFormField(
                value = username,
                onValueChange = { username = it.take(40) },
                label = "账号名",
                placeholder = "请输入 Yfuse 账号名",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                enabled = !app.accountBusy,
            )
            YfFormField(
                value = password,
                onValueChange = { password = it.take(128) },
                label = "密码",
                placeholder = "至少 ${MacAccountService.MIN_PASSWORD_CHARS} 位",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = AppIcons.Eye,
                trailingIconContentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                onTrailingIconClick = { passwordVisible = !passwordVisible },
                enabled = !app.accountBusy,
            )
            if (password.isNotEmpty() && password.length < MacAccountService.MIN_PASSWORD_CHARS) {
                Text(
                    "密码至少需要 ${MacAccountService.MIN_PASSWORD_CHARS} 位",
                    style = AppTypography.caption.regular,
                    color = palette.error,
                )
            }
            if (registerMode) {
                YfFormField(
                    value = inviteCode,
                    onValueChange = { inviteCode = it.trim().take(128) },
                    label = "邀请码",
                    placeholder = "请输入注册邀请码",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    enabled = !app.accountBusy,
                )
                YfFormField(
                    value = nickname,
                    onValueChange = { nickname = it.take(24) },
                    label = "昵称（可选）",
                    enabled = !app.accountBusy,
                )
                Text("选择头像", style = AppTypography.caption.strong, color = palette.sub)
                MacAvatarPicker(selected = avatarId, enabled = !app.accountBusy, onSelect = { avatarId = it })
            }
            app.accountError?.let { err ->
                Text(
                    err,
                    style = AppTypography.caption.medium,
                    color = palette.error,
                    modifier = Modifier.liveStatus(assertive = true),
                )
            }
            YfButton(
                label = if (registerMode) "注册账号" else "登录账号",
                onClick = {
                    val secret = password.toCharArray()
                    password = ""
                    passwordVisible = false
                    if (registerMode) {
                        app.registerAccount(username, secret, nickname.ifBlank { null }, avatarId, inviteCode.ifBlank { null })
                    } else {
                        app.loginAccount(username, secret)
                    }
                },
                enabled =
                    !app.accountBusy &&
                        username.isNotBlank() &&
                        password.length >= MacAccountService.MIN_PASSWORD_CHARS &&
                        (!registerMode || inviteCode.length >= 12),
                loading = app.accountBusy,
            )
            YfInlineLinkButton(
                label = if (registerMode) "已有账号？去登录" else "没有账号？创建一个",
                onClick = {
                    registerMode = !registerMode
                    password = ""
                    passwordVisible = false
                    app.accountError = null
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
                enabled = !app.accountBusy,
            )
        }
    }
}

@Composable
private fun SignedInMacAccountCards(
    app: MacController,
    state: MacAccountState.SignedIn,
) {
    val palette = LocalPalette.current
    val accentColors = LocalAccentColors.current
    val user = state.session.user
    var nickname by remember(user.id, user.nickname) { mutableStateOf(user.nickname) }
    var avatarId by remember(user.id, user.avatarId) { mutableStateOf(user.avatarId) }
    var confirmUpload by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf(false) }

    LaunchedEffect(user.id) {
        app.refreshAccountSessions()
    }

    // 1. Profile card
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MacAvatarBadge(avatarId = avatarId, label = nickname.ifBlank { user.username })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        nickname.ifBlank { user.nickname },
                        style = AppTypography.section.strong,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("@${user.username}", style = AppTypography.caption.regular, color = palette.sub2)
                }
                StatusBadgePill(
                    label = if (nickname != user.nickname || avatarId != user.avatarId) "未保存" else "已登录",
                    dotColor = if (nickname == user.nickname && avatarId == user.avatarId) Brand.Online else Color(0xFFD58A3A),
                )
            }
            YfFormField(
                value = nickname,
                onValueChange = { nickname = it.take(24) },
                label = "昵称",
                enabled = !app.accountBusy,
            )
            Text("选择头像", style = AppTypography.caption.strong, color = palette.sub)
            MacAvatarPicker(selected = avatarId, enabled = !app.accountBusy, onSelect = { avatarId = it })
            YfButton(
                label = "保存资料",
                onClick = { app.updateAccountProfile(nickname, avatarId) },
                enabled = !app.accountBusy && nickname.isNotBlank() && (nickname != user.nickname || avatarId != user.avatarId),
                loading = app.accountBusy,
                tone = YfButtonTone.Secondary,
            )
        }
    }

    // 2. End-to-end encrypted cloud sync card (aligned with Android AccountSettingsScreen)
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AppIcons.Cloud, null, tint = accentColors.accent, modifier = Modifier.size(18.dp))
                Text("端到端加密云同步", style = AppTypography.section.strong, color = palette.text, modifier = Modifier.weight(1f))
                StatusBadgePill(
                    label = if (app.accountBusy || state.syncing) "同步中" else if (state.cloudHasData) "云端就绪" else "云端为空",
                    dotColor = if (state.cloudHasData) Brand.Online else Color(0xFFD58A3A),
                )
            }
            val numStyle = AppTypography.caption.regular.copy(fontFeatureSettings = "tnum")
            val updatedText =
                state.lastSyncedAtEpochMs?.let { " · 更新于 ${SessionDateFormatter.format(Instant.ofEpochMilli(it))}" }.orEmpty()
            Text(
                "云端版本 ${state.syncVersion}$updatedText",
                style = numStyle,
                color = palette.sub2,
            )
            Text(
                app.accountError ?: state.message ?: "点击「恢复云端」可立即导入 Android 端保存的 Emby / Jellyfin 服务器与片单。",
                style = AppTypography.caption.medium,
                color =
                    when {
                        app.accountError != null -> palette.error
                        state.message != null -> accentColors.accent
                        else -> palette.sub
                    },
                modifier = Modifier.liveStatus(),
            )
            Spacer(Modifier.height(2.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
                OverlayButton(
                    label = "恢复云端",
                    onClick = { confirmRestore = true },
                    modifier = Modifier.weight(1f),
                    tone = OverlayButtonTone.Primary,
                    enabled = !app.accountBusy && state.cloudHasData,
                    loading = app.accountBusy,
                )
                OverlayButton(
                    label = "上传本机",
                    onClick = { confirmUpload = true },
                    modifier = Modifier.weight(1f),
                    tone = OverlayButtonTone.Plain,
                    enabled = !app.accountBusy,
                )
                OverlayButton(
                    label = "清空云端",
                    onClick = { confirmClear = true },
                    modifier = Modifier.weight(1f),
                    tone = OverlayButtonTone.Destructive,
                    enabled = !app.accountBusy && state.cloudHasData,
                )
            }
        }
    }

    val missing = app.data.servers.count { app.accessFor(it).needsSignIn }
    if (missing > 0) {
        SettingsCard {
            SettingRow("恢复授权", "$missing 台服务器需要登录", embedded = true,
                onClick = app::recoverServerSessions, icon = AppIcons.SettingsSync,
                iconTint = com.yfuse.core.designsystem.SettingTint.sync,
                supporting = "只检查相同地址和账号的云端授权，验证成功后保存在本机。",
                enabled = !app.accountBusy && !app.connecting, loading = app.accountBusy)
        }
    }

    // 3. Active device sessions card
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "已登录设备（${app.accountSessions.size}）",
                    style = AppTypography.section.strong.copy(fontFeatureSettings = "tnum"),
                    color = palette.text,
                    modifier = Modifier.weight(1f),
                )
                YfInlineLinkButton(
                    label = "刷新",
                    onClick = app::refreshAccountSessions,
                    enabled = !app.accountBusy,
                )
            }
            if (app.accountSessions.isEmpty()) {
                Text("当前仅显示已加载的会话。", style = AppTypography.caption.regular, color = palette.sub2)
            } else {
                app.accountSessions.forEachIndexed { idx, session ->
                    if (idx > 0) SettingsDivider()
                    val lastSeen = SessionDateFormatter.format(Instant.ofEpochMilli(session.lastSeenAtEpochMs))
                    SettingRow(
                        title = session.deviceName.ifBlank { "未知设备" } + if (session.current) "（当前设备）" else "",
                        supporting = "最近活跃：$lastSeen",
                        trailingLabel = if (session.current) "当前" else "下线",
                        embedded = true,
                        showChevron = false,
                        destructive = !session.current,
                        enabled = !session.current && !app.accountBusy,
                        onClick = { if (!session.current) app.revokeAccountSession(session.id) },
                    )
                }
            }
        }
    }

    // 4. Sign out card
    SettingsCard {
        SettingRow(
            title = "退出 Yfuse 账号",
            supporting = "退出后暂停云端同步，本机已保存的服务器和观看记录保留",
            embedded = true,
            destructive = true,
            showChevron = false,
            enabled = !app.accountBusy,
            onClick = { confirmLogout = true },
        )
    }

    if (confirmRestore) {
        ConfirmDialog(
            title = "从云端恢复服务器与片单？",
            message = "将用云端版本 ${state.syncVersion} 的 Emby / Jellyfin 服务器、外观与个人片单同步到这台 Mac。",
            confirmLabel = "立即恢复",
            onConfirm = {
                confirmRestore = false
                app.restoreFromCloud()
            },
            onDismiss = { confirmRestore = false },
        )
    }
    if (confirmUpload) {
        ConfirmDialog(
            title = "上传本机数据到云端？",
            message = "会保留 Android 端独有的弹幕、Plex 和片头标记配置，并同步这台 Mac 的服务器与个人片单。",
            confirmLabel = "上传",
            onConfirm = {
                confirmUpload = false
                app.uploadToCloud()
            },
            onDismiss = { confirmUpload = false },
        )
    }
    if (confirmClear) {
        ConfirmDialog(
            title = "清空云端同步数据？",
            message = "清空后服务器上的加密备份会被删除，本机数据与账号仍保留。",
            confirmLabel = "清空",
            destructive = true,
            onConfirm = {
                confirmClear = false
                app.clearCloudSync()
            },
            onDismiss = { confirmClear = false },
        )
    }
    if (confirmLogout) {
        ConfirmDialog(
            title = "退出 Yfuse 账号？",
            message = "退出后将清除本机账号令牌与同步密钥，本机媒体服务器和历史记录不受影响。",
            confirmLabel = "退出",
            destructive = true,
            onConfirm = {
                confirmLogout = false
                app.logoutAccount()
            },
            onDismiss = { confirmLogout = false },
        )
    }
}

@Composable
internal fun MacAvatarBadge(
    avatarId: Int,
    label: String,
    sizeDp: Int = 44,
) {
    val bg = AvatarColors[avatarId.floorMod(AvatarColors.size)]
    val glyph = label.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
    Box(
        Modifier.size(sizeDp.dp).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, style = AppTypography.section.strong, color = Color.White)
    }
}

@Composable
private fun MacAvatarPicker(
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val accentColors = LocalAccentColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AvatarColors.forEachIndexed { idx, color ->
            val isSelected = idx == selected.floorMod(AvatarColors.size)
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(color)
                    .then(
                        if (isSelected) Modifier.border(2.5.dp, accentColors.accent, CircleShape) else Modifier,
                    ).pressable(enabled = enabled, focusShape = CircleShape, onClick = { onSelect(idx) })
                    .semantics {
                        this.selected = isSelected
                        contentDescription = "头像 ${idx + 1}"
                    },
            )
        }
    }
}

private fun Int.floorMod(n: Int): Int = ((this % n) + n) % n
