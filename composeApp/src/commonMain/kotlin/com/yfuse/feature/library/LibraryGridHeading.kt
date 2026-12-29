package com.yfuse.feature.library

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import com.yfuse.app.LocalWideWindow
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalSharedTransitionScope
import com.yfuse.core.designsystem.calmMotion

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.libraryHeading(
    serverId: String?,
    libraryId: String?,
): Modifier {
    val scope = LocalSharedTransitionScope.current ?: return this
    if (serverId == null ||
        libraryId == null ||
        LocalWideWindow.current ||
        LocalAccessibilityOptions.current.reduceMotion ||
        calmMotion()
    ) {
        return this
    }
    val visibility = LocalNavAnimatedContentScope.current
    return with(scope) {
        this@libraryHeading.sharedElement(
            sharedContentState = rememberSharedContentState(listOf("library-heading", serverId, libraryId)),
            animatedVisibilityScope = visibility,
        )
    }
}
