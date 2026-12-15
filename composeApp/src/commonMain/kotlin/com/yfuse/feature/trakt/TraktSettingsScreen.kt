package com.yfuse.feature.trakt

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.arkivanov.mvikotlin.core.store.Store
import com.arkivanov.mvikotlin.extensions.coroutines.states
import com.arkivanov.mvikotlin.main.store.DefaultStoreFactory
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OperationFeedback
import com.yfuse.core.designsystem.OperationTone
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.ThemeText
import com.yfuse.core.designsystem.contentHandoff
import com.yfuse.core.designsystem.liveStatus
import com.yfuse.core.trakt.TraktOperation
import com.yfuse.core.trakt.TraktRepository
import com.yfuse.feature.profile.SettingsPage
import com.yfuse.feature.profile.rememberComposedPageStore
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TraktSettingsScreen(
    store: Store<TraktSettingsIntent, TraktSettingsState, Nothing>,
    onBack: () -> Unit,
    onOpenAccount: (() -> Unit)? = null,
) {
    val settings by store.states.collectAsState(store.state)
    val state = settings.trakt
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var showMergePreview by remember(state.connected, state.signedIn, state.lastLibrarySyncAt) { mutableStateOf(false) }
    var copiedCode by remember(state.challenge) { mutableStateOf(false) }
    LaunchedEffect(copiedCode, state.challenge) {
        if (copiedCode) {
            delay(1500)
            copiedCode = false
        }
    }
    DisposableEffect(store) {
        store.accept(TraktSettingsIntent.PageShown)
        onDispose { store.accept(TraktSettingsIntent.PageHidden) }
    }
    if (showMergePreview && state.connected && !state.busy) {
        FirstTraktMergePreview(
            onDismiss = { showMergePreview = false },
            onConfirm = {
                showMergePreview = false
                store.accept(TraktSettingsIntent.SyncLibrary)
            },
        )
    }
    SettingsPage(title = "Trakt", subtitle = "账号连接、观看记录与清单同步", onBack = onBack) {
        item {
            Section(title = "账号连接") {
                SettingsCard {
                    SettingRow(
                        "连接状态",
                        when {
                            !state.signedIn -> "请先登录 Yfuse 账号"
                            state.connected -> "已连接当前家庭资料"
                            state.busy -> "正在处理…"
                            else -> "未连接"
                        },
                        embedded = true,
                        icon = AppIcons.User,
                        iconTint = accent.accent,
                    )
                    if (!state.signedIn && onOpenAccount != null) {
                        SettingsDivider()
                        SettingRow(
                            "登录 Yfuse 账号",
                            "登录后返回此页连接 Trakt",
                            embedded = true,
                            icon = AppIcons.User,
                            iconTint = accent.accent,
                            onClick = onOpenAccount,
                        )
                    } else if (state.signedIn && !state.connected && state.challenge == null) {
                        SettingsDivider()
                        SettingRow(
                            "连接 Trakt",
                            if (settings.canConnect) {
                                "打开授权"
                            } else if (state.busy) {
                                "正在处理…"
                            } else {
                                "暂时无法授权"
                            },
                            embedded = true,
                            icon = AppIcons.Refresh,
                            iconTint = accent.accent,
                            loading = state.busy && state.operation == TraktOperation.Authorize,
                            onClick =
                                if (settings.canConnect) {
                                    (
                                        {
                                            store.accept(TraktSettingsIntent.Connect)
                                        }
                                    )
                                } else {
                                    null
                                },
                        )
                    }
                    if (state.signedIn &&
                        state.configuration?.let { !it.deviceAvailable && !it.oauthAvailable } == true
                    ) {
                        SettingsDivider()
                        SettingRow(
                            "接入状态",
                            "服务尚未配置，暂时无法授权",
                            embedded = true,
                            icon = AppIcons.Info,
                            iconTint = accent.accent,
                        )
                    }
                    if (state.connected) {
                        var confirmDisconnect by remember { mutableStateOf(false) }
                        SettingsDivider()
                        SettingRow(
                            "断开 Trakt",
                            "解除当前资料的连接",
                            embedded = true,
                            icon = AppIcons.Close,
                            iconTint = palette.error,
                            destructive = true,
                            onClick = { confirmDisconnect = true },
                        )
                        if (confirmDisconnect) {
                            ConfirmDialog(
                                title = "断开 Trakt 连接？",
                                message = "停止当前资料的 Trakt 同步和进度上报。本机观看记录仍会保留。",
                                confirmLabel = "断开",
                                destructive = true,
                                onConfirm = {
                                    confirmDisconnect = false
                                    store.accept(TraktSettingsIntent.Disconnect)
                                },
                                onDismiss = { confirmDisconnect = false },
                            )
                        }
                    }
                }
            }
        }
        state.challenge?.let { challenge ->
            item {
                Section(title = "完成授权") {
                    SettingsCard {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ThemeText(
                                if (challenge.userCode == null) "在 Trakt 网页确认授权后返回" else "在 Trakt 网页输入下方授权码，确认后返回",
                                style = AppTypography.body.medium,
                                color = palette.text,
                            )
                            challenge.userCode?.let { code ->
                                SelectionContainer {
                                    ThemeText(
                                        code,
                                        modifier = Modifier.fillMaxWidth(),
                                        style = AppTypography.section.strong.copy(fontFamily = FontFamily.Monospace),
                                        color = accent.accent,
                                    )
                                }
                                ThemeText(
                                    challenge.verificationUrl,
                                    style = AppTypography.caption.regular,
                                    color = palette.sub2,
                                )
                            }
                        }
                        challenge.userCode?.let { code ->
                            SettingsDivider()
                            SettingRow(
                                "复制授权码",
                                if (copiedCode) "已复制到剪贴板" else "用于 Trakt 设备授权",
                                embedded = true,
                                onClick = {
                                    clipboard.setText(AnnotatedString(code))
                                    copiedCode = true
                                },
                            )
                        }
                        settings.verificationPage?.let { page ->
                            SettingsDivider()
                            SettingRow(
                                "打开授权网页",
                                "前往 Trakt",
                                embedded = true,
                                onClick = { uriHandler.openUri(page) },
                            )
                        }
                        SettingsDivider()
                        SettingRow("取消授权", "结束本次授权", embedded = true, onClick = {
                            store.accept(TraktSettingsIntent.CancelAuthorization)
                        })
                    }
                }
            }
        }
        if (state.connected) {
            item {
                Section(title = "导入与同步") {
                    SettingsCard {
                        SettingRow(
                            "一键同步全部",
                            if (state.operation == TraktOperation.FullSync) {
                                state.message.orEmpty()
                            } else {
                                "播放记录 · 收藏 · 待看列表"
                            },
                            embedded = true,
                            loading = state.operation == TraktOperation.FullSync,
                            onClick =
                                if (state.busy) {
                                    null
                                } else {
                                    (
                                        {
                                            if (state.lastLibrarySyncAt == null) {
                                                showMergePreview = true
                                            } else {
                                                store.accept(TraktSettingsIntent.SyncLibrary)
                                            }
                                        }
                                    )
                                },
                        )
                        if (state.operation == TraktOperation.FullSync) {
                            SettingsDivider()
                            SettingRow("停止同步", "已完成内容会保留", embedded = true, onClick = {
                                store.accept(TraktSettingsIntent.CancelLibrarySync)
                            })
                        }
                        state.lastLibrarySyncAt?.let { time ->
                            SettingsDivider()
                            SettingRow(
                                "上次完成同步",
                                remember(
                                    time,
                                ) { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time)) },
                                embedded = true,
                            )
                        }
                        SettingsDivider()
                        SettingRow(
                            "导入想看单",
                            if (state.busy && state.operation == TraktOperation.Watchlist) "正在导入想看单…" else "合并到当前资料",
                            embedded = true,
                            loading = state.busy && state.operation == TraktOperation.Watchlist,
                            onClick = if (state.busy) null else ({ store.accept(TraktSettingsIntent.ImportWatchlist) }),
                        )
                        SettingsDivider()
                        SettingRow(
                            "导入观看历史",
                            if (state.busy && state.operation == TraktOperation.History) "正在导入观看历史…" else "合并到当前资料",
                            embedded = true,
                            loading = state.busy && state.operation == TraktOperation.History,
                            onClick = if (state.busy) null else ({ store.accept(TraktSettingsIntent.ImportHistory) }),
                        )
                        SettingsDivider()
                        SwitchRow("播放上报", state.scrobbling, true, onChange = {
                            store.accept(TraktSettingsIntent.SetScrobbling(it))
                        })
                        if (state.pending > 0) {
                            SettingsDivider()
                            SettingRow(
                                "重试待上报内容",
                                state.pending.toString() + " 项",
                                embedded = true,
                                onClick =
                                    if (state.busy) {
                                        null
                                    } else {
                                        ({ store.accept(TraktSettingsIntent.RetryPending) })
                                    },
                            )
                        }
                    }
                }
            }
        }
        item {
            Section(title = "同步范围") {
                SettingsCard {
                    ThemeText(
                        "一键同步会双向合并当前家庭资料的收藏与待看列表；已同步条目的新增、取消也会同步。初次合并保留本机删除决定，冲突时优先保留本次本机修改。\n\n" +
                            "观看历史仅合并有影片标识的已看电影与单集，不上传未看完的记录，不向 Trakt 删除历史，也不覆盖本机或媒体服务器的续播进度。\n\n" +
                            "播放上报可单独开启。仅有服务器内部编号、无法匹配或 Trakt 不支持的条目会跳过。",
                        style = AppTypography.caption.regular,
                        color = palette.sub2,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }
        state.syncResults.forEach { result ->
            item {
                androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = Dimens.pageHorizontal)) {
                    SettingsCard {
                        ThemeText(
                            result.summary,
                            style = AppTypography.body.regular,
                            color = if (result.error == null) palette.sub2 else palette.error,
                            modifier = Modifier.padding(14.dp).contentHandoff(result).liveStatus(),
                        )
                    }
                }
            }
        }
        listOfNotNull(state.message, state.error).forEach { notice ->
            item {
                OperationFeedback(
                    notice,
                    tone =
                        when {
                            notice == state.error -> OperationTone.Error
                            state.busy -> OperationTone.Working
                            else -> OperationTone.Info
                        },
                    modifier = Modifier.padding(horizontal = Dimens.pageHorizontal).contentHandoff(notice),
                )
            }
        }
    }
}

/**
 * The same page for the television's settings, which swap their pages in place rather than through
 * the phone's page stack; the store lives as long as the page is composed there.
 */
@Composable
fun TraktSettingsScreen(
    repository: TraktRepository,
    onBack: () -> Unit,
    television: Boolean = false,
) {
    val store =
        rememberComposedPageStore(repository, television) {
            // The app's StoreFactory is this one; the television reaches the page without it.
            TraktSettingsStoreFactory(DefaultStoreFactory(), repository, television).create()
        }
    TraktSettingsScreen(store, onBack)
}

@Composable
private fun FirstTraktMergePreview(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val personal =
        remember {
            org.koin.core.context.GlobalContext
                .get()
                .getOrNull<com.yfuse.core.personal.PersonalLibraryRepository>()
        }
    val library = personal?.state?.collectAsState()?.value
    val scope = remember { personal?.scopeToken }
    val summary =
        if (library != null) {
            val completed = library.history.count { it.completed }
            "「${library.activeProfile.name}」本机有收藏 ${library.favorites.size} 项、想看 ${library.watchLater.size} 项、已看 $completed 条。"
        } else {
            "将合并当前家庭资料的本机记录。"
        }
    ConfirmDialog(
        title = "首次同步到 Trakt",
        message =
            summary + "\n\n收藏与想看双向合并，首次冲突保留本机删除决定。已看历史只合并可匹配的影片和单集，续播进度不变。" +
                "以上为本机范围，实际增减以同步结果为准。",
        confirmLabel = "开始合并",
        dismissLabel = "暂不合并",
        onConfirm = { if (scope == personal?.scopeToken) onConfirm() else onDismiss() },
        onDismiss = onDismiss,
    )
}
