package com.yfuse.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.LivingPosterHeroState
import com.yfuse.core.designsystem.rememberLivingPosterHeroState
import com.yfuse.core.model.TmdbItem

/** A new recommendation batch starts with its new lead; ordinary state updates keep the selection. */
@Composable
internal fun rememberHomeRecommendationHeroState(items: List<TmdbItem>): LivingPosterHeroState {
    val ids = items.map { "${it.mediaType}:${it.id}" }
    return key(ids) { rememberLivingPosterHeroState(ids) }
}

internal enum class HeroCaptionLayout { Full, Compact, Minimal }

/** Keep clear of the measured header and reserve the bottom space used by the page indicator. */
internal fun heroCaptionLayout(
    belowHeader: Dp,
    fontScale: Float,
    hasIndicator: Boolean,
): HeroCaptionLayout {
    val available = belowHeader - if (hasIndicator) 36.dp else 16.dp
    return when {
        available < 165.dp * fontScale -> HeroCaptionLayout.Minimal
        available < 248.dp * fontScale -> HeroCaptionLayout.Compact
        else -> HeroCaptionLayout.Full
    }
}
