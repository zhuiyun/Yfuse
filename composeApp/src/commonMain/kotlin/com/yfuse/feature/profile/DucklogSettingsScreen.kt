package com.yfuse.feature.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.LocalAccentColors
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.Section
import com.yfuse.core.designsystem.SettingRow
import com.yfuse.core.designsystem.SettingTint
import com.yfuse.core.designsystem.SettingsCard
import com.yfuse.core.designsystem.SettingsDivider
import com.yfuse.core.designsystem.SwitchRow
import com.yfuse.core.designsystem.YfButton
import com.yfuse.core.designsystem.YfButtonTone
import com.yfuse.core.ducklog.DUCKLOG_SITE
import com.yfuse.core.ducklog.DucklogRepository
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun DucklogSettingsScreen(
    repository: DucklogRepository,
    onBack: () -> Unit,
    onAccount: () -> Unit,
) {
    val state by repository.state.collectAsState()
    val palette = LocalPalette.current
    val accent = LocalAccentColors.current
    val uri = LocalUriHandler.current
    var failed by remember { mutableStateOf<String?>(null) }
    val link = state.link

    fun open(path: String) {
        val url = DUCKLOG_SITE + path
        failed = if (runCatching { uri.openUri(url) }.isFailure) "无法打开浏览器，请访问 $url" else null
    }

    fun login() {
        failed = null
        val url = repository.startBrowserLogin() ?: return
        if (runCatching { uri.openUri(url) }.isFailure) {
            repository.cancelPairing()
            failed = "无法打开登录页，请检查默认浏览器或使用设备码"
        }
    }

    SettingsPage("Ducklog", subtitle = "账号授权、观看记录与清单同步", onBack = onBack) {
        item(key = "account") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.pageHorizontal)
                    .background(accent.container.copy(alpha = 0.40f), AppShapes.card)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val code = state.code
                val username = state.username
                Text(
                    when {
                        username != null -> "@$username"
                        code != null -> "在 Ducklog 输入配对码"
                        else -> "连接观影记录"
                    },
                    style = AppTypography.hero.strong,
                    color = palette.text,
                )
                if (code != null) {
                    Text(code, style = AppTypography.display.strong, color = palette.text)
                }
                Text(
                    when {
                        !state.signedIn -> "先登录 Yfuse。每个账号和家庭资料独立授权。"
                        username != null -> "只同步当前 Yfuse 账号和家庭资料。收藏和想看会双向更新，取消也会同步。"
                        state.awaitingBrowser -> "请在浏览器中登录目标账号并同意授权，完成后选择用 Yfuse 打开。"
                        code != null -> "在浏览器中登录要同步的账号，输入上方配对码并同意授权，再返回此页。"
                        else -> "授权后自动同步本资料已有和新增的收藏、想看、已看记录与播放进度，也会补入可访问媒体服的收藏和稍后看。请核对登录账号。"
                    },
                    style = AppTypography.body.reading,
                    color = palette.sub,
                )
                when {
                    !state.signedIn -> YfButton("登录 Yfuse", onAccount, Modifier.fillMaxWidth())
                    username != null -> {
                        SwitchRow(
                            title = "自动同步 Ducklog",
                            checked = state.enabled,
                            embedded = true,
                            onChange = repository::enable,
                        )
                        YfButton(
                            "断开此账号",
                            repository::disconnect,
                            Modifier.fillMaxWidth(),
                            tone = YfButtonTone.Secondary,
                        )
                    }
                    state.awaitingBrowser -> {
                        YfButton("重新打开登录页", ::login, Modifier.fillMaxWidth())
                        YfButton(
                            "取消登录",
                            repository::cancelPairing,
                            Modifier.fillMaxWidth(),
                            tone = YfButtonTone.Secondary,
                        )
                    }
                    state.busy -> {
                        if (code != null) {
                            YfButton("打开 Ducklog 授权", { open("/activate") }, Modifier.fillMaxWidth())
                        } else {
                            Text("正在连接 Ducklog…", color = palette.sub, style = AppTypography.body.medium)
                        }
                        YfButton(
                            "取消授权",
                            repository::cancelPairing,
                            Modifier.fillMaxWidth(),
                            tone = YfButtonTone.Secondary,
                        )
                    }
                    else -> {
                        YfButton("登录 Ducklog 并开启同步", ::login, Modifier.fillMaxWidth())
                        YfButton(
                            "使用设备码配对",
                            repository::connect,
                            Modifier.fillMaxWidth(),
                            tone = YfButtonTone.Secondary,
                        )
                    }
                }
                state.message?.let { Text(it, style = AppTypography.body.medium, color = palette.text) }
                failed?.let { Text(it, style = AppTypography.body.medium, color = palette.error) }
            }
        }
        if (link != null && state.enabled) {
            item(key = "library") {
                Section(title = "自动同步") {
                    SettingsCard {
                        Column(
                            Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                state.syncProgress ?: "收藏、想看和已看记录随修改更新",
                                style = AppTypography.body.medium,
                                color = palette.text,
                            )
                            for (result in state.results) {
                                Text(
                                    result.summary,
                                    style = AppTypography.caption.medium,
                                    color = if (result.error == null) palette.sub else palette.error,
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = "server") {
            Section(title = "媒体服务器") {
                SettingsCard {
                    SettingRow(
                        "Emby Webhook",
                        embedded = true,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                        supporting = "如果已配置服务器通知，切换账号后仍会发往原账号。共用 Emby 用户时，请先停用对应通知。",
                        icon = AppIcons.SettingsServer,
                        iconTint = SettingTint.library,
                    )
                    SettingsDivider()
                    SettingRow(
                        "管理 Ducklog 集成",
                        "网页",
                        embedded = true,
                        onClick = { open("/settings/integrations") },
                        icon = AppIcons.SettingsLink,
                        iconTint = SettingTint.sync,
                    )
                }
            }
        }
    }
}
