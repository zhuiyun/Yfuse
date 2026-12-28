package com.yfuse.windows

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.yfuse.desktop.DesktopLibraryTest

internal class WinLibraryTest : DesktopLibraryTest() {
    override val pageSize = PAGE

    @Composable
    override fun render(app: WinController) {
        DesktopHome(app, remember { loadBrandMark() })
    }
}
