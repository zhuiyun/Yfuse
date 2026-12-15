package com.yfuse.core.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.yfuse.core.data.PlatformRatingsRepository
import com.yfuse.core.model.MediaRating
import com.yfuse.core.model.validRatings
import org.koin.core.context.GlobalContext

/** Retains source provenance; offscreen slides do not fetch and changing identity cancels work. */
@Composable
fun rememberPlatformRatings(
    identity: Any?,
    type: String,
    providerIds: Map<String, String>,
    existing: List<MediaRating>,
    active: Boolean = true,
): List<MediaRating> {
    var extra by remember(identity, type, providerIds) { mutableStateOf(emptyList<MediaRating>()) }
    LaunchedEffect(identity, type, providerIds, active) {
        if (!active) return@LaunchedEffect
        val repository =
            runCatching { GlobalContext.get().get<PlatformRatingsRepository>() }.getOrNull()
                ?: return@LaunchedEffect
        extra = repository.ratings(type, providerIds)
    }
    return remember(existing, extra) { (existing + extra).validRatings() }
}
