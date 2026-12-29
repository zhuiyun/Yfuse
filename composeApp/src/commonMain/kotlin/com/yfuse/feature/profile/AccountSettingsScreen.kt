package com.yfuse.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.yfuse.app.systemNavigationContentInset
import com.yfuse.core.account.AccountRepository
import com.yfuse.core.account.AccountState
import com.yfuse.core.account.IssuedInviteCode
import com.yfuse.core.account.canIssueInvites
import com.yfuse.core.data.WatchTogetherPreferences
import com.yfuse.core.designsystem.ActionToast
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.DisclosureContent
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.HapticSignal
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.OverlayButton
import com.yfuse.core.designsystem.OverlayButtonTone
import com.yfuse.core.designsystem.SettingIconTile
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.WatchAvatar
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfButtonTone
import com.yfuse.core.designsystem.YfFormField
import com.yfuse.core.designsystem.YfInlineLinkButton
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.overlayAction
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.rememberDisclosureProgress
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.personal.PersonalLibraryRepository
import com.yfuse.core.util.rememberShareHandler
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/** Mirrors the minimum the repository and the account service both enforce. */
private const val MIN_PASSWORD_LENGTH = 8

@Composable
internal fun AccountSettingsScreen(
    account: AccountRepository,
    onBack: () -> Unit,
    onOpenSessions: () -> Unit,
    onOpenSyncStatus: (() -> Unit)? = null,
    forWatchTogether: Boolean = false,
) {
    val state by account.state.collectAsState()
    val palette = LocalPalette.current
    // 保存资料 and 退出账号 both end with the card redrawing itself into something that looks
    // like it always did. AccountRepository publishes no completion of its own, so the
    // confirmation is posted from the callbacks that already know the call succeeded.
    var notice by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().statusBarsPadding().imePadding(),
            contentPadding =
                PaddingValues(
                    top = SettingsHeaderTop,
                    bottom = systemNavigationContentInset(),
                    start = Dimens.pageHorizontal,
                    end = Dimens.pageHorizontal,
                ),
            verticalArrangement = Arrangement.spacedBy(Dimens.space.lg),
        ) {
            motionItem { AccountHeader(onBack) }
            onOpenSyncStatus?.let { open ->
                motionItem {
                    YfButton("个人数据与播放同步状态", open)
                    Spacer(Modifier.height(Dimens.space.sm))
                    Text(
                        "个人清单与历史合并同步；下面的服务器与设置备份仍需手动操作。",
                        style = AppTypography.caption.regular,
                        color = palette.sub,
                    )
                }
            }
            when (val current = state) {
                AccountState.Restoring ->
                    motionItem {
                        AccountCard {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OrbProgress(size = 22.dp)
                                Spacer(Modifier.width(Dimens.space.md))
                                Text(
                                    "正在安全恢复账号…",
                                    modifier = Modifier.weight(1f, fill = false),
                                    style = AppTypography.body.medium,
                                    color = palette.sub,
                                )
                            }
                        }
                    }

                is AccountState.RestoreFailed ->
                    motionItem {
                        AccountCard {
                            Text("暂时无法恢复账号", style = AppTypography.body.strong, color = palette.text)
                            Spacer(Modifier.height(Dimens.space.sm))
                            Text(current.message, style = AppTypography.caption.regular, color = palette.sub)
                            Spacer(Modifier.height(Dimens.space.md))
                            YfButton(
                                label = "重试",
                                onClick = account::retryRestore,
                            )
                        }
                    }

                AccountState.SignedOut ->
                    motionItem {
                        SignedOutAccountCard(account, forWatchTogether)
                    }

                is AccountState.SignedIn ->
                    motionItem {
                        SignedInAccountCard(
                            account = account,
                            state = current,
                            onOpenSessions = onOpenSessions,
                            onNotice = { notice = it },
                        )
                    }
            }

            motionItem { EncryptionInfoCard() }
        }

        ActionToast(
            message = notice,
            onDismiss = { notice = null },
        )
    }
}

@Composable
private fun SignedOutAccountCard(
    account: AccountRepository,
    forWatchTogether: Boolean,
) {
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()
    var registerMode by rememberSaveable { mutableStateOf(false) }
    var username by rememberSaveable { mutableStateOf("") }
    // Passwords must not enter Android's saved-instance-state Bundle.
    var password by remember { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var nickname by rememberSaveable { mutableStateOf("") }
    var avatarId by rememberSaveable { mutableStateOf(0) }
    var inviteCode by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AccountCard {
        Text(
            if (registerMode) "创建 Yfuse 账号" else "登录 Yfuse 账号",
            style = AppTypography.body.strong,
            color = palette.text,
        )
        Spacer(Modifier.height(5.dp))
        Text(
            if (forWatchTogether) "登录后将返回一起看，可创建或加入房间" else "登录后同步个人内容与播放进度",
            style = AppTypography.caption.regular,
            color = palette.sub2,
        )
        Spacer(Modifier.height(Dimens.space.lg))
        YfFormField(
            value = username,
            onValueChange = { username = it.take(40) },
            label = "账号名",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
            placeholder = "请输入账号名",
            enabled = !busy,
        )
        Spacer(Modifier.height(Dimens.space.md))
        YfFormField(
            value = password,
            onValueChange = { password = it.take(128) },
            label = "密码",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            placeholder = "至少 $MIN_PASSWORD_LENGTH 位",
            visualTransformation =
                if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = AppIcons.Eye,
            trailingIconContentDescription =
                if (passwordVisible) "隐藏密码" else "显示密码",
            onTrailingIconClick = { passwordVisible = !passwordVisible },
            enabled = !busy,
        )
        if (password.isNotEmpty() && password.length < MIN_PASSWORD_LENGTH) {
            Text("密码至少需要 $MIN_PASSWORD_LENGTH 位", color = palette.error, style = AppTypography.caption.regular)
        }
        if (registerMode) {
            Spacer(Modifier.height(9.dp))
            YfFormField(
                value = inviteCode,
                onValueChange = { inviteCode = it.trim().take(128) },
                label = "邀请码",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                enabled = !busy,
            )
            Spacer(Modifier.height(9.dp))
            YfFormField(
                value = nickname,
                onValueChange = { nickname = it.take(24) },
                label = "昵称（可选）",
                enabled = !busy,
            )
            Spacer(Modifier.height(11.dp))
            Text("头像", style = AppTypography.caption.strong, color = palette.sub)
            Spacer(Modifier.height(7.dp))
            AvatarPicker(avatarId, enabled = !busy, onSelect = { avatarId = it })
        }
        error?.let {
            Spacer(Modifier.height(9.dp))
            Text(
                it,
                style = AppTypography.caption.medium,
                color = palette.error,
                // A failed sign-in or sign-up stops what the person was doing: say it at once.
                modifier = Modifier.liveStatus(assertive = true),
            )
        }
        Spacer(Modifier.height(18.dp))
        YfButton(
            label = if (registerMode) "注册账号" else "登录账号",
            onClick = {
                busy = true
                error = null
                val secret = password.toCharArray()
                password = ""
                passwordVisible = false
                scope.launch {
                    val result =
                        if (registerMode) {
                            account.register(
                                username = username,
                                password = secret,
                                nickname = nickname.ifBlank { null },
                                avatarId = avatarId,
                                inviteCode = inviteCode,
                            )
                        } else {
                            account.login(username, secret)
                        }
                    result.exceptionOrNull()?.let { error = "操作失败，请稍后重试" }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            enabled =
                !busy &&
                    username.isNotBlank() &&
                    password.length >= MIN_PASSWORD_LENGTH &&
                    (!registerMode || inviteCode.length >= 12),
            loading = busy,
        )
        YfInlineLinkButton(
            label = if (registerMode) "已有账号？去登录" else "没有账号？创建一个",
            onClick = {
                registerMode = !registerMode
                password = ""
                passwordVisible = false
                error = null
            },
            modifier = Modifier.align(Alignment.CenterHorizontally),
            enabled = !busy,
        )
    }
}

private enum class AccountOperation {
    Profile,
    Password,
    Upgrade,
    Export,
    Logout,
    Upload,
    Download,
    Clear,
    Invite,
    Delete,
}

@Composable
private fun SignedInAccountCard(
    account: AccountRepository,
    state: AccountState.SignedIn,
    onOpenSessions: () -> Unit,
    onNotice: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val scope = rememberCoroutineScope()
    val user = state.session.user
    var nickname by rememberSaveable(user.id) { mutableStateOf(user.nickname) }
    var avatarId by rememberSaveable(user.id) { mutableStateOf(user.avatarId) }
    var operation by remember(user.id) { mutableStateOf<AccountOperation?>(null) }
    val busy = operation != null
    var localError by remember { mutableStateOf<String?>(null) }
    var showPasswordForm by remember { mutableStateOf(false) }
    var currentPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var confirmClearRemote by remember { mutableStateOf(false) }
    var confirmUpload by remember { mutableStateOf(false) }
    var partial by remember(state.session.user.id) { mutableStateOf<AccountRepository.PartialRestore?>(null) }
    var confirmDownload by remember { mutableStateOf(false) }
    var sessionCount by remember(user.id) { mutableStateOf<Int?>(null) }
    var confirmDeleteAccount by remember { mutableStateOf(false) }
    var deletePassword by remember { mutableStateOf("") }
    var showUpgradeForm by remember { mutableStateOf(false) }
    var upgradePassword by remember { mutableStateOf("") }
    // Invite plaintext is intentionally not saveable and is discarded as soon as its dialog
    // closes. The service cannot show the same code again.
    var issuedInvite by remember { mutableStateOf<IssuedInviteCode?>(null) }
    val share = rememberShareHandler()
    val personal = remember { GlobalContext.get().get<PersonalLibraryRepository>() }

    LaunchedEffect(user.nickname, user.avatarId) {
        nickname = user.nickname
        avatarId = user.avatarId
    }

    LaunchedEffect(user.id) {
        account.sessions().onSuccess { loaded ->
            sessionCount = deduplicateAccountSessions(loaded).size
        }
        account.refreshEncryptionUpgradeOffer()
    }

    AccountCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AccountAvatar(avatarId)
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    nickname.ifBlank { user.nickname },
                    style = AppTypography.section.strong,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text("@${user.username}", style = AppTypography.caption.regular, color = palette.sub2)
            }
            AccountStatusBadge(
                label = if (nickname != user.nickname || avatarId != user.avatarId) "未保存" else "已登录",
                active = nickname == user.nickname && avatarId == user.avatarId,
            )
        }
        Spacer(Modifier.height(15.dp))
        YfFormField(
            value = nickname,
            onValueChange = { nickname = it.take(24) },
            label = "昵称",
            enabled = !busy && !state.syncing,
        )
        Spacer(Modifier.height(Dimens.space.md))
        Text("选择头像", style = AppTypography.caption.strong, color = palette.sub)
        Spacer(Modifier.height(Dimens.space.sm))
        AvatarPicker(
            selected = avatarId,
            enabled = !busy && !state.syncing,
            onSelect = { avatarId = it },
        )
        Spacer(Modifier.height(Dimens.space.lg))
        AccountActionGroup(actionCount = 2) { actionModifier ->
            YfButton(
                label = "保存资料",
                onClick = {
                    operation = AccountOperation.Profile
                    localError = null
                    scope.launch {
                        account
                            .updateProfile(nickname, avatarId)
                            .onSuccess { onNotice("资料已保存") }
                            .onFailure { localError = "保存失败，请检查输入和网络后重试" }
                        operation = null
                    }
                },
                modifier = actionModifier,
                enabled = !busy && !state.syncing && nickname.isNotBlank(),
                loading = operation == AccountOperation.Profile,
            )
            YfButton(
                label = if (showPasswordForm) "收起密码" else "修改密码",
                onClick = {
                    showPasswordForm = !showPasswordForm
                    currentPassword = ""
                    newPassword = ""
                    confirmPassword = ""
                    localError = null
                },
                modifier = actionModifier,
                enabled = !busy && !state.syncing,
                tone = YfButtonTone.Secondary,
            )
        }
        if (showPasswordForm) {
            Spacer(Modifier.height(Dimens.space.md))
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = AppShapes.control,
                            fill = palette.card2,
                            border = palette.border,
                            over = palette.card,
                            sheen = 0.48f,
                        ).padding(12.dp),
            ) {
                var passwordsVisible by remember { mutableStateOf(false) }
                var passwordFormError by remember { mutableStateOf<String?>(null) }
                YfFormField(
                    value = currentPassword,
                    onValueChange = {
                        currentPassword = it.take(128)
                        passwordFormError = null
                    },
                    label = "当前密码",
                    visualTransformation =
                        if (passwordsVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = AppIcons.Eye,
                    trailingIconContentDescription = if (passwordsVisible) "隐藏密码" else "显示密码",
                    onTrailingIconClick = { passwordsVisible = !passwordsVisible },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !busy,
                )
                Spacer(Modifier.height(9.dp))
                YfFormField(
                    value = newPassword,
                    onValueChange = {
                        newPassword = it.take(128)
                        passwordFormError = null
                    },
                    label = "新密码（至少 $MIN_PASSWORD_LENGTH 位）",
                    visualTransformation =
                        if (passwordsVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = AppIcons.Eye,
                    trailingIconContentDescription = if (passwordsVisible) "隐藏密码" else "显示密码",
                    onTrailingIconClick = { passwordsVisible = !passwordsVisible },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !busy,
                )
                Spacer(Modifier.height(9.dp))
                YfFormField(
                    value = confirmPassword,
                    onValueChange = {
                        confirmPassword = it.take(128)
                        passwordFormError = null
                    },
                    label = "确认新密码",
                    visualTransformation =
                        if (passwordsVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = AppIcons.Eye,
                    trailingIconContentDescription = if (passwordsVisible) "隐藏密码" else "显示密码",
                    onTrailingIconClick = { passwordsVisible = !passwordsVisible },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    enabled = !busy,
                )
                passwordFormError?.let { error ->
                    Spacer(Modifier.height(Dimens.space.sm))
                    Text(
                        error,
                        style = AppTypography.caption.medium,
                        color = palette.error,
                    )
                }
                Spacer(Modifier.height(Dimens.space.md))
                YfButton(
                    label = "确认修改密码",
                    onClick = {
                        if (newPassword != confirmPassword) {
                            passwordFormError = "两次输入的新密码不一致"
                        } else {
                            operation = AccountOperation.Password
                            passwordFormError = null
                            localError = null
                            val currentSecret = currentPassword.toCharArray()
                            val newSecret = newPassword.toCharArray()
                            currentPassword = ""
                            newPassword = ""
                            confirmPassword = ""
                            scope.launch {
                                val result = account.changePassword(currentSecret, newSecret)
                                result.exceptionOrNull()?.let {
                                    passwordFormError = "修改失败，请核对当前密码和新密码要求"
                                }
                                if (result.isSuccess) showPasswordForm = false
                                operation = null
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled =
                        !busy &&
                            currentPassword.isNotEmpty() &&
                            newPassword.length >= MIN_PASSWORD_LENGTH &&
                            confirmPassword.length >= MIN_PASSWORD_LENGTH,
                    loading = operation == AccountOperation.Password,
                )
            }
        }
    }

    Spacer(Modifier.height(Dimens.space.lg))
    AccountSectionCard(
        title = "访问与安全",
        icon = AppIcons.Lock,
        iconTint = SettingTint.general,
    ) {
        if (user.canIssueInvites()) {
            SettingRow(
                title = "注册邀请",
                supporting = "生成一次性邀请码，明文仅显示一次",
                trailingLabel = "生成",
                loading = operation == AccountOperation.Invite,
                enabled = !busy && !state.syncing,
                showChevron = false,
                onClick = {
                    operation = AccountOperation.Invite
                    localError = null
                    scope.launch {
                        account
                            .issueInvite()
                            .onSuccess { issuedInvite = it }
                            .onFailure { localError = "生成邀请码失败" }
                        operation = null
                    }
                },
            )
            AccountSectionDivider()
        }
        if (state.encryptionUpgradeAvailable) {
            SettingRow(
                title = "升级登录加密",
                supporting = "升级后密码不再发送到服务器，其他设备会退出登录。旧版 Yfuse 将无法登录，须先更新；此升级不可撤销",
                trailingLabel = if (showUpgradeForm) "收起" else "升级",
                enabled = !busy && !state.syncing,
                showChevron = false,
                onClick = {
                    showUpgradeForm = !showUpgradeForm
                    upgradePassword = ""
                    localError = null
                },
            )
            if (showUpgradeForm) {
                var upgradePasswordVisible by remember { mutableStateOf(false) }
                Column(Modifier.fillMaxWidth().padding(vertical = Dimens.space.sm)) {
                    YfFormField(
                        value = upgradePassword,
                        onValueChange = { upgradePassword = it.take(128) },
                        label = "当前密码",
                        visualTransformation =
                            if (upgradePasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = AppIcons.Eye,
                        trailingIconContentDescription = if (upgradePasswordVisible) "隐藏密码" else "显示密码",
                        onTrailingIconClick = { upgradePasswordVisible = !upgradePasswordVisible },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        enabled = !busy,
                    )
                    Spacer(Modifier.height(Dimens.space.md))
                    YfButton(
                        label = "确认升级并退出其他设备",
                        onClick = {
                            operation = AccountOperation.Upgrade
                            localError = null
                            val secret = upgradePassword.toCharArray()
                            upgradePassword = ""
                            scope.launch {
                                account
                                    .upgradeEncryption(secret)
                                    .onSuccess {
                                        showUpgradeForm = false
                                        onNotice("账号已升级为更安全的登录方式")
                                    }.onFailure { localError = "升级失败" }
                                operation = null
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy && upgradePassword.isNotEmpty(),
                        loading = operation == AccountOperation.Upgrade,
                    )
                }
            }
            AccountSectionDivider()
        }
        SettingRow(
            title = "登录与会话",
            supporting = "查看和管理已登录设备",
            trailingLabel = sessionCount?.let { "$it" },
            onClick = onOpenSessions,
        )
    }

    Spacer(Modifier.height(Dimens.space.lg))
    AccountSectionCard(
        title = "数据与隐私",
        icon = AppIcons.Download,
        iconTint = SettingTint.downloads,
    ) {
        SettingRow(
            title = "安全导出账号数据",
            supporting = "不包含密码或登录令牌",
            enabled = !busy,
            loading = operation == AccountOperation.Export,
            onClick = {
                operation = AccountOperation.Export
                scope.launch {
                    account
                        .exportAccount()
                        .onSuccess(share::shareText)
                        .onFailure { localError = "导出失败" }
                    operation = null
                }
            },
        )
        AccountSectionDivider()
        SettingRow(
            title = "永久删除账号",
            supporting = "账号、会话与云端数据将不可恢复",
            destructive = true,
            enabled = !busy,
            onClick = { confirmDeleteAccount = true },
        )
    }

    Spacer(Modifier.height(Dimens.space.lg))
    AccountSectionCard(
        title = "端到端加密同步",
        icon = AppIcons.Cloud,
        iconTint = SettingTint.sync,
        status = if (state.syncing) "同步中" else "已就绪",
    ) {
        Text(
            "云端版本 ${state.syncVersion} · 个人内容自动同步",
            style = AppTypography.caption.regular,
            color = palette.sub2,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            text = localError ?: state.message ?: SYNC_IDLE_HINT,
            style = AppTypography.caption.medium,
            color =
                when {
                    localError != null -> palette.error
                    state.message != null -> accent.accent
                    else -> palette.sub2
                },
            minLines = 2,
        )
        Spacer(Modifier.height(Dimens.space.md))
        AccountActionGroup(actionCount = 3) { actionModifier ->
            OverlayButton(
                label = "上传本机",
                onClick = { confirmUpload = true },
                modifier = actionModifier,
                tone = OverlayButtonTone.Primary,
                enabled = !busy && !state.syncing,
                loading = operation == AccountOperation.Upload,
            )
            OverlayButton(
                label = "恢复云端",
                onClick = { confirmDownload = true },
                modifier = actionModifier,
                tone = OverlayButtonTone.Primary,
                enabled = !busy && !state.syncing && state.cloudHasData,
                loading = operation == AccountOperation.Download,
            )
            OverlayButton(
                // Clearing the cloud copy keeps its own destructive action and confirmation.
                label = "清空云端",
                onClick = { confirmClearRemote = true },
                modifier = actionModifier,
                tone = OverlayButtonTone.Destructive,
                enabled = !busy && !state.syncing && state.cloudHasData,
                loading = operation == AccountOperation.Clear,
            )
        }
    }

    Spacer(Modifier.height(Dimens.space.lg))
    var confirmLogout by remember { mutableStateOf(false) }
    AccountSectionCard(
        title = "账号操作",
        icon = AppIcons.User,
    ) {
        SettingRow(
            title = "退出 Yfuse 账号",
            destructive = true,
            enabled = !busy && !state.syncing,
            loading = operation == AccountOperation.Logout,
            dense = true,
            onClick = {
                if (!personal.policy.value.canManageServers) {
                    // The repository refuses a child profile's sign-out, and says nothing: the
                    // notice below would have confirmed a sign-out that never happened.
                    onNotice("儿童资料不能退出 Yfuse 账号，请用家长 PIN 切换到成人资料")
                } else {
                    confirmLogout = true
                }
            },
        )
    }
    if (confirmLogout) {
        ConfirmDialog(
            title = "退出 Yfuse 账号？",
            message = "退出后将暂停云端加密同步，本地已保存的数据不受影响。",
            confirmLabel = "退出",
            destructive = true,
            onConfirm = {
                confirmLogout = false
                operation = AccountOperation.Logout
                onNotice("已退出 Yfuse 账号")
                scope.launch {
                    account.logout()
                    operation = null
                }
            },
            onDismiss = { confirmLogout = false },
        )
    }

    if (confirmUpload) {
        ConfirmDialog(
            title = "用本机数据覆盖云端？",
            message =
                "云端当前的同步数据会被这台设备上的服务器、弹幕绑定和同步设置替换，" +
                    "不能撤销。",
            confirmLabel = "上传",
            onConfirm = {
                confirmUpload = false
                operation = AccountOperation.Upload
                localError = null
                scope.launch {
                    // Failures already surface through the repository's status message.
                    account.uploadNow()
                    operation = null
                }
            },
            onDismiss = { confirmUpload = false },
        )
    }

    if (confirmDownload) {
        ConfirmDialog(
            title = if (partial == null) "用云端数据覆盖本机？" else "只恢复其余分类？",
            message =
                partial?.let { "以下分类超限，保留本机内容：${it.parts.joinToString("、")}。其余分类将按云端版本恢复，不能撤销。" }
                    ?: "这台设备上的服务器、弹幕绑定和同步设置会被云端版本 " +
                    "${state.syncVersion} 替换，不能撤销。",
            confirmLabel = "恢复",
            onConfirm = {
                confirmDownload = false
                operation = AccountOperation.Download
                localError = null
                scope.launch {
                    val consent = partial
                    partial = null
                    val problem = account.downloadNow(consent).exceptionOrNull()
                    if (problem is AccountRepository.PartialRestore) {
                        partial = problem
                        confirmDownload = true
                    }
                    operation = null
                }
            },
            onDismiss = {
                partial = null
                confirmDownload = false
            },
        )
    }

    if (confirmClearRemote) {
        // Was the app's last stock Material `AlertDialog` — an opaque M3 surface with M3
        // typography and radii, in the middle of a glass app. Same question, same two ways
        // out, in the one overlay material everything else uses.
        ConfirmDialog(
            title = "清空云端数据？",
            message = "只删除这个账号的云端同步密文；账号、昵称头像和本机数据都会保留。",
            confirmLabel = "确认清空",
            destructive = true,
            onConfirm = {
                confirmClearRemote = false
                operation = AccountOperation.Clear
                localError = null
                scope.launch {
                    val result = account.clearRemoteSync()
                    result.exceptionOrNull()?.let { localError = "清空失败" }
                    operation = null
                }
            },
            onDismiss = { confirmClearRemote = false },
        )
    }

    if (confirmDeleteAccount) {
        val dismissDelete = {
            deletePassword = ""
            confirmDeleteAccount = false
        }
        GlassDialog(onDismiss = dismissDelete) {
            val palette = LocalPalette.current
            com.yfuse.core.designsystem
                .OverlayHeader("永久删除账号？", onClose = dismissDelete)
            Spacer(Modifier.height(Dimens.space.sm))
            Text(
                "账号、所有登录会话及云端加密数据将永久删除。此操作不能撤销。",
                style = AppTypography.body.regular,
                color = palette.body,
            )
            Spacer(Modifier.height(Dimens.space.md))
            var deletePasswordVisible by remember { mutableStateOf(false) }
            val deletingAccount = operation == AccountOperation.Delete
            var deleteError by remember { mutableStateOf<String?>(null) }
            YfFormField(
                value = deletePassword,
                onValueChange = {
                    deletePassword = it.take(128)
                    deleteError = null
                },
                label = "当前密码",
                visualTransformation =
                    if (deletePasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = AppIcons.Eye,
                trailingIconContentDescription = if (deletePasswordVisible) "隐藏密码" else "显示密码",
                onTrailingIconClick = { deletePasswordVisible = !deletePasswordVisible },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                enabled = !deletingAccount,
            )
            deleteError?.let { error ->
                Spacer(Modifier.height(Dimens.space.sm))
                Text(
                    error,
                    style = AppTypography.caption.medium,
                    color = palette.error,
                    modifier = Modifier.liveStatus(assertive = true),
                )
            }
            Spacer(Modifier.height(Dimens.space.md))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
            ) {
                YfButton(
                    label = "取消",
                    tone = YfButtonTone.Secondary,
                    modifier = Modifier.weight(1f),
                    enabled = !deletingAccount,
                    onClick = dismissDelete,
                )
                YfButton(
                    label = "永久删除",
                    tone = YfButtonTone.Destructive,
                    modifier = Modifier.weight(1f),
                    enabled = !deletingAccount && deletePassword.isNotEmpty(),
                    loading = operation == AccountOperation.Delete,
                    onClick = {
                        val password = deletePassword.toCharArray()
                        deletePassword = ""
                        operation = AccountOperation.Delete
                        deleteError = null
                        scope.launch {
                            account
                                .deleteAccount(password)
                                .onSuccess { confirmDeleteAccount = false }
                                .onFailure { deleteError = "账号删除失败" }
                            operation = null
                        }
                    },
                )
            }
        }
    }

    issuedInvite?.let { invite ->
        InviteCredentialSheet(
            invite = invite,
            onDismiss = { issuedInvite = null },
            onCopyAndClose = {
                share.copySensitiveText(invite.code)
                issuedInvite = null
            },
        )
    }
}

/**
 * A generated invite is a one-time credential, not an ordinary confirmation message. Keeping it
 * in a bottom layer gives the code a stable, selectable reading area and makes the destructive
 * effect of dismissing it explicit without framing the glass with another dark outline.
 */
@Composable
internal fun InviteCredentialSheet(
    invite: IssuedInviteCode,
    onCopyAndClose: () -> Unit,
    onDismiss: () -> Unit,
) {
    var keepingOpen by remember(invite.code) { mutableStateOf(false) }

    GlassDialog(
        onDismiss = onDismiss,
        alignment = Alignment.BottomCenter,
        contentPadding = 20.dp,
        properties =
            DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                // The code is a one-time credential: keep it out of screenshots and the recents preview.
                securePolicy = SecureFlagPolicy.SecureOn,
            ),
    ) {
        val palette = LocalPalette.current
        val accent = LocalAccentColors.current
        Column(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(AppShapes.pill)
                    .background(palette.sub2.copy(alpha = 0.42f)),
            )
            Spacer(Modifier.height(Dimens.space.lg))
            Row(
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingIconTile(AppIcons.Lock, SettingTint.general, size = 42.dp)
                Column(Modifier.weight(1f)) {
                    Text("邀请码已生成", style = AppTypography.section.strong, color = palette.text)
                    Spacer(Modifier.height(2.dp))
                    Text("一次性安全凭证", style = AppTypography.caption.medium, color = palette.sub2)
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                "这是一次性明文。关闭后无法再次查看，请现在复制并通过可信渠道发送。",
                style = AppTypography.body.regular,
                color = palette.error,
            )
            Spacer(Modifier.height(Dimens.space.lg))
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .liquidGlass(
                            shape = AppShapes.control,
                            fill = palette.card2,
                            border = null,
                            over = palette.card,
                            sheen = 0.42f,
                        ).padding(horizontal = Dimens.space.lg, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("一次性邀请码", style = AppTypography.caption.medium, color = palette.sub2)
                Spacer(Modifier.height(Dimens.space.sm))
                Text(
                    formatInviteCodeForDisplay(invite.code),
                    modifier = Modifier.fillMaxWidth(),
                    style = AppTypography.body.strong.copy(fontFamily = FontFamily.Monospace),
                    color = accent.accent,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(9.dp))
                Text(
                    "有效期至 ${formatInviteExpiryUtc(invite.expiresAtEpochMs)}",
                    modifier = Modifier.fillMaxWidth(),
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(Dimens.space.lg))
            InvitePrimaryAction(
                label = "复制并关闭",
                onClick = overlayAction(onCopyAndClose),
            )
            Text(
                text = if (keepingOpen) "已保留在当前页面" else "暂不关闭",
                modifier =
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .pressable(
                            haptic = HapticSignal.Select,
                            onClickLabel = "暂不关闭",
                            onClick = { keepingOpen = true },
                        ).touchTarget()
                        .padding(horizontal = Dimens.space.lg, vertical = 10.dp),
                style = AppTypography.body.strong,
                color = if (keepingOpen) palette.sub2 else accent.accent,
            )
        }
    }
}

@Composable
private fun InvitePrimaryAction(
    label: String,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .pressableTarget(
                    AppShapes.control,
                    haptic = HapticSignal.Confirm,
                    onClickLabel = label,
                    onClick = onClick,
                ).liquidGlass(
                    shape = AppShapes.control,
                    fill = accent.accent,
                    border = null,
                    over = palette.card,
                    sheen = 0f,
                ).padding(horizontal = 18.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = AppTypography.body.strong, color = accent.onAccent)
    }
}

internal fun formatInviteCodeForDisplay(code: String): String = code.trim().chunked(8).joinToString("  ")

internal fun formatInviteExpiryUtc(epochMs: Long): String {
    val dayMs = 86_400_000L
    val hourMs = 3_600_000L
    val minuteMs = 60_000L
    var days = epochMs.coerceAtLeast(0L) / dayMs + 719_468L
    val era = days / 146_097L
    val dayOfEra = days - era * 146_097L
    val yearOfEra =
        (dayOfEra - dayOfEra / 1_460L + dayOfEra / 36_524L - dayOfEra / 146_096L) / 365L
    var year = yearOfEra + era * 400L
    val dayOfYear = dayOfEra - (365L * yearOfEra + yearOfEra / 4L - yearOfEra / 100L)
    val monthPrime = (5L * dayOfYear + 2L) / 153L
    val day = dayOfYear - (153L * monthPrime + 2L) / 5L + 1L
    val month = monthPrime + if (monthPrime < 10L) 3L else -9L
    if (month <= 2L) year++
    val withinDay = epochMs.coerceAtLeast(0L) % dayMs
    val hour = withinDay / hourMs
    val minute = (withinDay % hourMs) / minuteMs
    return buildString {
        append(year.toString().padStart(4, '0'))
        append('-')
        append(month.toString().padStart(2, '0'))
        append('-')
        append(day.toString().padStart(2, '0'))
        append(' ')
        append(hour.toString().padStart(2, '0'))
        append(':')
        append(minute.toString().padStart(2, '0'))
        append(" UTC")
    }
}

internal fun formatSessionActivity(
    epochMs: Long,
    nowEpochMs: Long = System.currentTimeMillis(),
): String {
    val elapsedMs = (nowEpochMs - epochMs).coerceAtLeast(0L)
    return when {
        elapsedMs < 60_000L -> "刚刚"
        elapsedMs < 60 * 60_000L -> "${elapsedMs / 60_000L} 分钟前"
        elapsedMs < 24 * 60 * 60_000L -> "${elapsedMs / (60 * 60_000L)} 小时前"
        elapsedMs < 30L * 24 * 60 * 60_000L -> "${elapsedMs / (24 * 60 * 60_000L)} 天前"
        else -> "较早"
    }
}

/**
 * What the sync card's status line says when it has no news.
 *
 * It is the warning that used to sit *under* the two buttons, which is where a warning about
 * what a button does goes unread. Standing it in the slot the buttons report into means it is
 * the thing you are already looking at when you reach for them, and it keeps that slot from
 * being empty. The explanation can grow with the user's font size.
 */
private const val SYNC_IDLE_HINT =
    "清单、历史与追剧自动合并；服务器与设置不会自动同步，上传覆盖云端，恢复覆盖本机。"

@Composable
private fun AccountActionGroup(
    actionCount: Int,
    content: @Composable (Modifier) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < 96.dp * fontScale * actionCount + 8.dp * (actionCount - 1)
        if (stacked) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            ) {
                content(Modifier.fillMaxWidth())
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            ) {
                content(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AccountHeader(onBack: () -> Unit) {
    val palette = LocalPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            // Past the list's own inset, into the corner — see [SettingsBackButton].
            .offset(x = SettingsBackInset - Dimens.pageHorizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsBackButton(onBack)
        Column(Modifier.weight(1f).padding(start = Dimens.space.md)) {
            Text("账号与同步", style = AppTypography.section.strong, color = palette.text)
            Text("资料、登录安全与云端同步", style = AppTypography.caption.regular, color = palette.sub2)
        }
    }
}

@Composable
private fun AccountCard(content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    val shape = AppShapes.sheet
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(palette.card.compositeOver(palette.background), shape)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        content = content,
    )
}

@Composable
private fun AccountSectionCard(
    title: String,
    icon: ImageVector,
    iconTint: Color = SettingTint.account,
    status: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    AccountCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SettingIconTile(icon, iconTint, size = 34.dp)
            Spacer(Modifier.width(Dimens.space.md))
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = AppTypography.body.strong,
                color = palette.text,
            )
            status?.let {
                Text(
                    text = it,
                    modifier =
                        Modifier
                            .liquidGlass(
                                shape = AppShapes.pill,
                                fill = accent.container.copy(alpha = 0.52f),
                                border = null,
                                over = palette.card,
                                sheen = 0.42f,
                            ).padding(horizontal = Dimens.space.md, vertical = 5.dp),
                    style = AppTypography.caption.strong,
                    color = accent.accent,
                )
            }
        }
        Spacer(Modifier.height(Dimens.space.md))
        content()
    }
}

@Composable
private fun AccountStatusBadge(
    label: String,
    active: Boolean,
) {
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val color = if (active) palette.success else accent.accent
    Text(
        text = label,
        modifier =
            Modifier
                .liquidGlass(
                    shape = AppShapes.pill,
                    fill = color.copy(alpha = if (palette.isDark) 0.18f else 0.11f),
                    border = null,
                    over = palette.card,
                    sheen = 0.40f,
                ).padding(horizontal = Dimens.space.md, vertical = 5.dp),
        style = AppTypography.caption.strong,
        color = color,
    )
}

@Composable
private fun AccountSectionDivider() {
    val palette = LocalPalette.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.border.copy(alpha = 0.58f)),
    )
}

@Composable
private fun EncryptionInfoCard() {
    val palette = LocalPalette.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    val disclosure = rememberDisclosureProgress(expanded)
    AccountCard {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .pressable(
                        haptic = HapticSignal.Select,
                        onClickLabel = if (expanded) "收起加密说明" else "展开加密说明",
                        onClick = { expanded = !expanded },
                    ).touchTarget()
                    .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingIconTile(AppIcons.Lock, SettingTint.general, size = 34.dp)
            Spacer(Modifier.width(Dimens.space.md))
            Column(Modifier.weight(1f)) {
                Text("加密说明", style = AppTypography.body.strong, color = palette.text)
                Text(
                    "AES-256-GCM · 密码只在本机派生密钥",
                    style = AppTypography.caption.regular,
                    color = palette.sub2,
                )
            }
            Icon(
                imageVector = AppIcons.ChevronRight,
                contentDescription = null,
                tint = palette.sub2,
                modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = disclosure.value * 90f },
            )
        }
        DisclosureContent(expanded, disclosure) {
            Spacer(Modifier.height(13.dp))
            Text(
                "服务器令牌、手动保存的服务器密码、弹幕源链接和同步设置会在本机使用 AES-256-GCM " +
                    "加密后上传，服务器数据库只保存密文。升级登录加密后，Yfuse 账号密码在本机派生两把钥匙，" +
                    "一把交给服务器核对身份，另一把打开同步密钥，服务器收不到密码本身。",
                style = AppTypography.caption.regular,
                color = palette.sub,
            )
            Spacer(Modifier.height(7.dp))
            Text(
                "服务器即使被完全控制也无法直接解密，但弱密码仍可能被离线猜出，请使用足够长的密码。" +
                    "升级登录加密并上传后，可在 HTTPS 服务器编辑页选择「管理同步密码」。旧授权无法恢复原密码。一起看设备 ID、缓存、离线文件、" +
                    "诊断日志和最近搜索不会同步。",
                style = AppTypography.caption.regular,
                color = palette.sub2,
            )
        }
    }
}

/**
 * The eight avatars, drawn as the avatars they are.
 *
 * This used to render `id + 1` — eight grey circles reading 1 to 8 — while the very same
 * ids are drawn as 🍿 🎬 🌙 🚀 🐱 🐼 🦊 ✨ everywhere 一起看 shows a participant. Picking
 * one here therefore told the user nothing about what they had picked, and the number
 * they were choosing between existed in no other part of the app.
 */
@Composable
private fun AvatarPicker(
    selected: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    LazyRow(
        modifier = Modifier.selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
    ) {
        motionItems(WatchTogetherPreferences.AVATAR_COUNT) { id ->
            // WatchAvatar carries its own selected ring, so there is no glass layer here.
            WatchAvatar(
                avatarId = id,
                size = 42.dp,
                selected = id == selected,
                modifier =
                    Modifier
                        .pressable(
                            enabled = enabled,
                            haptic = HapticSignal.Select,
                            role = Role.RadioButton,
                            onClick = { onSelect(id) },
                        ).semantics {
                            this.selected = id == selected
                            contentDescription = "头像 ${id + 1}"
                        }.touchTarget(),
            )
        }
    }
}

/**
 * The signed-in identity always reflects the chosen avatar.
 *
 * Showing the nickname initial whenever a nickname existed hid every successful avatar
 * change, so saving looked broken even though the server and account state had updated.
 */
@Composable
private fun AccountAvatar(avatarId: Int) {
    WatchAvatar(avatarId = avatarId, size = 54.dp)
}
