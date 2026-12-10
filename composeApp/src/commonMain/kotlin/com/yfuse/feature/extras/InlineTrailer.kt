package com.yfuse.feature.extras

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yfuse.core.designsystem.LocalAccessibilityOptions
import com.yfuse.core.designsystem.Motion
import com.yfuse.core.model.MediaTrailer
import io.ktor.http.Url

/** Only media streams can replace the poster. Provider pages remain in the trailer picker. */
internal fun inlineTrailerUrls(trailers: List<MediaTrailer>): List<String> {
    val local = trailers.filterIsInstance<MediaTrailer.Local>().map { it.streamUrl }
    val remote =
        trailers.filterIsInstance<MediaTrailer.Remote>().mapNotNull { trailer ->
            val url = runCatching { Url(trailer.url) }.getOrNull() ?: return@mapNotNull null
            val extension = url.encodedPath.substringAfterLast('.', "").lowercase()
            trailer.url.takeIf { url.protocol.name in setOf("https", "http") && extension in trailerMediaExtensions }
        }
    return (local + remote).filter { it.isNotBlank() }.distinct()
}

private val trailerMediaExtensions = setOf("mp4", "m4v", "mov", "mkv", "webm", "m3u8", "mpd")

@Composable
internal fun HeroTrailer(
    urls: List<String>,
    modifier: Modifier,
) {
    if (urls.isEmpty()) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    if (!state.isAtLeast(Lifecycle.State.RESUMED)) return
    var index by remember(urls) { mutableStateOf(0) }
    val url = urls.getOrNull(index) ?: return
    key(url) {
        var started by remember { mutableStateOf(false) }
        val reveal =
            animateFloatAsState(
                if (started) 1f else 0f,
                Motion.tween(if (LocalAccessibilityOptions.current.reduceMotion) 0 else Motion.POSTER_FADE),
                label = "hero-trailer-first-frame",
            )
        InlineTrailerSurface(
            url = url,
            onFirstFrame = { started = true },
            onEnded = { index = if (started) urls.size else index + 1 },
            modifier = modifier.graphicsLayer { alpha = reveal.value },
        )
    }
}

@Composable
internal expect fun InlineTrailerSurface(
    url: String,
    onFirstFrame: () -> Unit,
    onEnded: () -> Unit,
    modifier: Modifier,
)
