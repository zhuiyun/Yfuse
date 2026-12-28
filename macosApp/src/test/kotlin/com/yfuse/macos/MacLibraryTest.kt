package com.yfuse.macos

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import com.yfuse.desktop.DesktopLibraryTest

internal class MacLibraryTest : DesktopLibraryTest() {
    override val pageSize = PAGE

    @Composable
    override fun render(app: MacController) {
        DesktopHome(app, remember { loadBrandMark() }, titleInset = 28.dp)
    }
}
