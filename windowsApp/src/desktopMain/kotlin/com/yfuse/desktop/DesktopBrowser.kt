package com.yfuse.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.contentHandoff

@Composable
internal fun DesktopBrowser(
    app: DesktopController,
    split: Boolean,
    sideDetail: Boolean,
    header: @Composable (DesktopTab, Boolean) -> Unit,
    content: @Composable (DesktopTab) -> Unit,
    detail: @Composable (DesktopMediaItem) -> Unit,
) {
    val calendar = app.tab == DesktopTab.Calendar && split && !sideDetail
    val page = if (calendar) DesktopTab.History else app.tab
    val divided = calendar || sideDetail
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            Modifier.weight(if (divided) .45f else 1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (page != DesktopTab.Calendar && page != DesktopTab.Search) header(page, divided)
            Box(Modifier.weight(1f).fillMaxWidth().contentHandoff(page), contentAlignment = Alignment.TopCenter) {
                key(page) {
                    when (page) {
                        DesktopTab.Library -> DesktopLibraryPage(app)
                        DesktopTab.Calendar -> DesktopCalendarPane(app)
                        DesktopTab.Search -> DesktopSearchPane(app)
                        else -> content(page)
                    }
                }
            }
        }
        if (divided) {
            Box(Modifier.width(1.dp).fillMaxHeight().background(LocalPalette.current.border))
            Box(Modifier.weight(.55f).fillMaxHeight()) {
                if (calendar) DesktopCalendarPane(app)
                else app.detail?.let { key(it.key) { detail(it) } }
            }
        }
    }
}
