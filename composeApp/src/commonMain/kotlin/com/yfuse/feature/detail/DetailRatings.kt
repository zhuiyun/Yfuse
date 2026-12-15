package com.yfuse.feature.detail

import androidx.compose.runtime.Composable
import com.yfuse.core.designsystem.rememberPlatformRatings
import com.yfuse.core.model.MediaDetail
import com.yfuse.core.model.displayRatings

@Composable
fun rememberRatedDetail(
    detail: MediaDetail?,
    serverId: String?,
): MediaDetail? {
    val ratings =
        rememberPlatformRatings(
            serverId to detail?.id,
            detail?.type.orEmpty(),
            detail?.providerIds.orEmpty(),
            detail?.displayRatings().orEmpty(),
        )
    return detail?.copy(ratings = ratings)
}
