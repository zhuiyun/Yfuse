package com.yfuse.feature.library

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.BackdropState
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.GlassSurfaceRole
import com.yfuse.core.designsystem.HeroTextShadow
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.glassControlSurface
import com.yfuse.core.designsystem.heroDurationLabel
import com.yfuse.core.designsystem.heroMediaTypeLabel
import com.yfuse.core.designsystem.pressableTarget
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

internal data class LibraryHeroPresentation(
    val playActionLabel: String,
)

internal val libraryHeroPresentation =
    LibraryHeroPresentation(
        playActionLabel = "播放影片",
    )

/** The media server and favourite actions use the same controls on touch and desktop. */
@Composable
internal fun LibraryHeroToolbar(
    serverName: String,
    favorite: Boolean,
    artworkBackdrop: BackdropState?,
    onToggleFavorite: () -> Unit,
    onToggleServerMenu: () -> Unit,
    onServerAnchorChanged: (Rect) -> Unit = {},
    favoriteEnabled: Boolean = true,
    extraAction: @Composable () -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f, fill = false)
                .onGloballyPositioned { onServerAnchorChanged(it.boundsInWindow()) }
                .pressableTarget(AppShapes.pill, onClickLabel = "切换媒体服务器", onClick = onToggleServerMenu)
                .shadow(GlassLift.control, AppShapes.pill)
                .glassControlSurface(
                    GlassSurfaceRole.Clear,
                    AppShapes.pill,
                    artworkBackdrop,
                    darkSurface = true,
                ).padding(horizontal = 13.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                AppIcons.Server,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(15.dp),
            )
            Text(
                serverName.ifBlank { "媒体库" },
                modifier = Modifier.weight(1f, fill = false),
                style = AppTypography.body.strong,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                AppIcons.ChevronDown,
                null,
                tint = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.size(10.dp),
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            extraAction()
            Box(
                Modifier
                    .pressableTarget(
                        CircleShape,
                        enabled = favoriteEnabled,
                        onClickLabel = if (favorite) "取消收藏" else "收藏",
                        onClick = onToggleFavorite,
                    ).size(38.dp)
                    .shadow(GlassLift.control, CircleShape)
                    .glassControlSurface(
                        GlassSurfaceRole.Clear,
                        CircleShape,
                        artworkBackdrop,
                        darkSurface = true,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (favorite) AppIcons.StarFilled else AppIcons.Star,
                    contentDescription = null,
                    tint =
                        if (favorite) {
                            LocalPalette.current.error
                        } else {
                            Color.White.copy(
                                alpha = 0.90f,
                            )
                        },
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
internal fun LibraryHeroCaption(
    type: String,
    year: Int?,
    runtimeMinutes: Int?,
    resumeSeconds: Long,
    overview: String?,
    artworkBackdrop: BackdropState?,
    onPlay: () -> Unit,
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    playEnabled: Boolean = true,
    ratings: @Composable () -> Unit = {},
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        title()
        val facts =
            listOfNotNull(
                year?.toString(),
                heroMediaTypeLabel(type),
                heroDurationLabel(runtimeMinutes),
            )
        if (facts.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = facts.joinToString(" · "),
                style = AppTypography.caption.medium.copy(shadow = HeroTextShadow),
                color = Color.White.copy(alpha = 0.86f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        overview?.takeIf { it.isNotBlank() }?.let { synopsis ->
            Spacer(Modifier.height(8.dp))
            Text(
                text = synopsis,
                style = AppTypography.synopsisPreview,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
        val series = type == "Series" || type == "Season"
        val playLabel =
            when {
                series -> "选集"
                resumeSeconds > 0 -> "继续播放 · ${resumeSeconds / 60}:${(resumeSeconds % 60).toString().padStart(2, '0')}"
                else -> libraryHeroPresentation.playActionLabel
            }
        Row(
            modifier =
                Modifier
                    .padding(top = 6.dp)
                    .pressableTarget(
                        AppShapes.pill,
                        enabled = playEnabled,
                        onClickLabel = playLabel,
                        onClick = onPlay,
                    ).then(
                        if (series) {
                            Modifier.border(1.dp, Color.White.copy(alpha = 0.78f), AppShapes.pill)
                        } else {
                            Modifier.glassControlSurface(
                                GlassSurfaceRole.Clear,
                                AppShapes.pill,
                                artworkBackdrop,
                                darkSurface = true,
                            )
                        },
                    ).padding(horizontal = 18.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(AppIcons.Play, null, tint = Color.White, modifier = Modifier.size(16.dp).offset(x = 1.5.dp))
            Text(
                playLabel,
                color = Color.White,
                style = AppTypography.body.strong.copy(shadow = HeroTextShadow, fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
        ratings()
    }
}
