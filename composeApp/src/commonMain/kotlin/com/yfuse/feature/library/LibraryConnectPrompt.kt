package com.yfuse.feature.library

import androidx.compose.runtime.Composable
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.PageHint
import com.yfuse.feature.servers.AddServerAction

@Composable
internal fun LibraryConnectPrompt(onAddServer: () -> Unit) {
    PageHint(
        title = "连接你的媒体库",
        text = "添加服务器后，就能在这里浏览影片和剧集。",
        icon = AppIcons.TabLibrary,
        actionContent = { AddServerAction(onAddServer) },
    )
}
