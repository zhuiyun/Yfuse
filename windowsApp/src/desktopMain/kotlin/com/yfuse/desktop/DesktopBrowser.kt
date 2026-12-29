package com.yfuse.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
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
    val shelf = app.library.destination.takeIf { page == DesktopTab.Library && app.data.active != null }
    val splitShelf = shelf != null && split && !sideDetail
    val shelfOnLeft = shelf != null && !splitShelf
    // Moving the same shelf between columns must retain its filter, position and pending request.
    val shelfContent = remember(app) {
        movableContentOf {
            val current = app.library.destination
            val server = app.data.active
            if (current != null && server != null) {
                key(server.id, current, app.library.revision) { ShelfGrid(app, server, current) }
            }
        }
    }
    // Keep the browsing positions when a shelf covers the home list on a compact
    // window, or when opening a detail temporarily moves the shelf to the left.
    val homeGrid = key(app.data.active?.id, app.showFeature) { rememberLazyGridState() }
    val shortcuts = key(app.data.active?.id) { rememberLazyListState() }
    val divided = calendar || sideDetail || splitShelf
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(
            Modifier.weight(if (divided) .45f else 1f).fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (page != DesktopTab.Calendar && page != DesktopTab.Search && page != DesktopTab.Home && !shelfOnLeft) header(page, divided)
            Box(Modifier.weight(1f).fillMaxWidth().contentHandoff(page), contentAlignment = Alignment.TopCenter) {
                key(page) {
                    when (page) {
                        DesktopTab.Library -> if (shelfOnLeft) shelfContent() else DesktopLibraryPage(app, homeGrid, shortcuts)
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
                when {
                    calendar -> DesktopCalendarPane(app)
                    splitShelf -> shelfContent()
                    else -> app.detail?.let { key(it.key) { detail(it) } }
                }
            }
        }
    }
}
