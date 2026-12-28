package com.yfuse.feature.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.GlassSearchField
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.LocalRouteVisible
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.designsystem.OrbProgress
import com.yfuse.core.designsystem.searchFieldArrival

@Composable
internal fun SearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
    selectRequest: Int = 0,
    motion: Modifier = Modifier,
    iconMotion: Modifier = Modifier,
    loading: Boolean = false,
    label: String = "搜索电影、剧集、演员",
) {
    val keyboard = LocalSoftwareKeyboardController.current
    GlassSearchField(
        value = query,
        selectRequest = selectRequest,
        onValueChange = onQueryChange,
        label = label,
        onClear = onClear,
        onSubmit = {
            onSubmit()
            keyboard?.hide()
        },
        modifier =
            Modifier
                .padding(horizontal = Dimens.pageHorizontal)
                .searchFieldArrival()
                .then(motion)
                .focusRequester(focusRequester),
        iconModifier = iconMotion,
    ) {
        val reduce = LocalAccessibilityOptions.current.reduceMotion || !LocalRouteVisible.current
        AnimatedVisibility(
            visible = loading,
            enter = fadeIn(Motion.tween(if (reduce) 0 else Motion.QUICK)),
            exit = fadeOut(Motion.tween(if (reduce) 0 else Motion.QUICK)),
        ) {
            Box(Modifier.size(SearchFieldOrbSize), contentAlignment = Alignment.Center) {
                OrbProgress(size = SearchFieldOrbSize, contentDescription = "正在搜索")
            }
        }
    }
}

/** The loader at the end of the field: the orb's ring needs a little more room than a 15dp glyph. */
private val SearchFieldOrbSize = 18.dp
