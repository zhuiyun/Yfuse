package com.yfuse.feature.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.LatencySeverity
import com.yfuse.core.data.PlaybackTrackRequest
import com.yfuse.core.data.ServerHealth
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.CinemaSelectionGroup
import com.yfuse.core.designsystem.DecorativeTints
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.DisclosureContent
import com.yfuse.core.designsystem.GlassLift
import com.yfuse.core.designsystem.LocalMediaSpecBadgesVisible
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.MediaSpecBadgeRow
import com.yfuse.core.designsystem.Palette
import com.yfuse.core.designsystem.RecommendBadge
import com.yfuse.core.designsystem.SKELETON_PHASE_STEP_MS
import com.yfuse.core.designsystem.SectionHeader
import com.yfuse.core.designsystem.SkeletonBlock
import com.yfuse.core.designsystem.cinemaSelectionTarget
import com.yfuse.core.designsystem.contentColorForSurface
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.liquidGlass
import com.yfuse.core.designsystem.motionItem
import com.yfuse.core.designsystem.motionItems
import com.yfuse.core.designsystem.motionItemsIndexed
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.rememberDisclosureProgress
import com.yfuse.core.designsystem.rememberTouchTargetFocus
import com.yfuse.core.designsystem.resolveArtworkPagePalette
import com.yfuse.core.designsystem.shadow
import com.yfuse.core.designsystem.skeletonSweep
import com.yfuse.core.designsystem.solidGlass
import com.yfuse.core.designsystem.touchTarget
import com.yfuse.core.model.MediaVersion
import com.yfuse.core.model.ServerSource
import com.yfuse.core.model.SourceInfo
import com.yfuse.core.model.compareMediaVersionsBestFirst
import com.yfuse.core.model.compareSourceInfoBestFirst
import com.yfuse.core.model.toSpecBadges
import com.yfuse.core.designsystem.ThemeIcon as Icon
import com.yfuse.core.designsystem.ThemeText as Text

/*
 * The sections of 详情页 that describe a *file* rather than a title.
 *
 * 媒体信息, 版本, 音轨/字幕 and 资源 all answer the same underlying question — which copy
 * of this am I about to watch, and is it the good one — and they all read the same
 * [MediaVersion]. Everything left in `DetailScreen.kt` is about the work itself: its
 * artwork, its synopsis, its cast, its episodes.
 */

/**
 * Best first: picture detail, bitrate, dynamic range, then audio quality.
 *
 * File size is deliberately last. It remains a useful fallback when a server omits bitrate
 * or stream metadata, but a bloated 1080p encode must not outrank a smaller genuine 4K file.
 * Display order only: which version is selected stays the server's own choice.
 */
internal fun List<MediaVersion>.bestVersionsFirst(): List<MediaVersion> =
    sortedWith { left, right ->
        compareMediaVersionsBestFirst(left, right).nonZero()
            ?: left.name
                .lowercase()
                .compareTo(right.name.lowercase())
                .nonZero()
            ?: left.id.compareTo(right.id)
    }

/**
 * Rank every server using raw media facts rather than parsing its preformatted quality label.
 * Unreachable/empty entries stay at the bottom; exact quality ties use the server identity so
 * the row cannot jump around when cross-server responses arrive in a different order.
 */
internal fun List<ServerSource>.bestSourcesFirst(): List<ServerSource> =
    sortedWith { left, right ->
        val leftAvailable = left.reachable && left.source != null && left.itemId != null
        val rightAvailable = right.reachable && right.source != null && right.itemId != null
        compareDescending(leftAvailable, rightAvailable).nonZero()
            ?: compareSourceInfoBestFirst(left.source, right.source).nonZero()
            ?: left.serverName
                .lowercase()
                .compareTo(right.serverName.lowercase())
                .nonZero()
            ?: left.serverId.compareTo(right.serverId)
    }

private fun <T : Comparable<T>> compareDescending(
    left: T?,
    right: T?,
): Int =
    when {
        left == right -> 0
        left == null -> 1
        right == null -> -1
        else -> right.compareTo(left)
    }

private fun Int.nonZero(): Int? = takeIf { it != 0 }

/** Whether there is enough evidence to honestly mark the first of several sources as Best. */
internal fun SourceInfo.hasQualityEvidence(): Boolean =
    videoWidth != null ||
        videoHeight != null ||
        bitrateBps != null ||
        videoRange != null ||
        videoBitDepth != null ||
        dolbyVision ||
        dolbyAtmos ||
        losslessAudio ||
        maxAudioChannels != null ||
        maxAudioBitrateBps != null ||
        sizeBytes != null

/**
 * The selected server's card, restated in terms of the version that will actually play.
 *
 * `sources` is fetched per *item* and describes that server's best file, so choosing a
 * different 版本 left the selected 资源 card asserting the old file's size, bitrate and
 * track counts — contradicting the 版本 card directly above it. Only the selected entry is
 * rewritten: the other servers are still being compared on the file they would open.
 */
internal fun List<ServerSource>.describing(
    version: MediaVersion?,
    selectedServerId: String?,
    selectedItemId: String?,
): List<ServerSource> {
    if (version == null) return this
    return map { entry ->
        val base = entry.source
        if (
            base == null ||
            entry.serverId != selectedServerId ||
            entry.itemId != selectedItemId
        ) {
            entry
        } else {
            entry.copy(source = version.restating(base))
        }
    }
}

/** Keep the resolved, playable copy visible even if the server's search omits it. */
internal fun List<ServerSource>.withResolvedCurrentSource(
    version: MediaVersion?,
    serverId: String?,
    serverName: String?,
    itemId: String?,
): List<ServerSource> {
    if (version == null || serverId == null || serverName == null || itemId == null) return this
    val current =
        ServerSource(
            serverId = serverId,
            serverName = serverName,
            isCurrent = true,
            source = version.restating(SourceInfo(version.qualityLabel, version.sizeLabel, version.bitrateLabel)),
            reachable = true,
            itemId = itemId,
        )
    return if (any { it.serverId == serverId }) {
        map { if (it.serverId == serverId) current else it }
    } else {
        this + current
    }
}

private fun MediaVersion.restating(base: SourceInfo): SourceInfo =
    base.copy(
        quality = qualityLabel,
        size = sizeLabel,
        bitrate = bitrateLabel,
        audioTrackCount = audioTracks.size,
        subtitleTrackCount = subtitleTracks.size,
        sizeBytes = sizeBytes,
        rangeLabel = videoRange ?: "SDR",
        dolbyVision = isDolbyVision,
        dolbyAtmos = hasDolbyAtmos,
        frameRate = video?.frameRateLabel ?: base.frameRate,
        videoWidth = video?.width,
        videoHeight = videoHeight ?: video?.height,
        bitrateBps = bitrateBps,
        videoRange = videoRange,
        videoBitDepth = video?.bitDepth,
        maxAudioChannels =
            audioTracks
                .mapNotNull { it.channelCount?.takeIf { count -> count > 0 } }
                .maxOrNull(),
        maxAudioBitrateBps =
            audioTracks
                .mapNotNull { it.bitrateBps?.takeIf { rate -> rate > 0 } }
                .maxOrNull(),
        losslessAudio = audioTracks.any { it.isLossless },
        videoCodec = videoCodec ?: video?.codec ?: base.videoCodec,
        audioCodecs =
            audioTracks
                .mapNotNull { track ->
                    listOfNotNull(track.codec, track.profile, track.displayTitle)
                        .joinToString(" ")
                        .trim()
                        .takeIf(String::isNotEmpty)
                }.ifEmpty { base.audioCodecs },
        container = container ?: base.container,
    )

/**
 * 媒体信息 — everything the server knows about the file that is actually playing.
 *
 * One card per stream rather than one table for the file: a release with a 国语 and a 原声
 * track differs only in the audio, and interleaving both into a single list would make the
 * difference impossible to read. Absent fields are dropped rather than shown as 未知 — the
 * list is already long, and "the server didn't say" is not worth a row of its own.
 */
@Composable
internal fun MediaInfoSection(
    version: MediaVersion,
    dateCreated: String?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val cardPalette = remember(palette) { mediaInfoCardPalette(palette) }
    var expanded by rememberSaveable(version.id) { mutableStateOf(true) }
    val disclosureProgress = rememberDisclosureProgress(expanded)
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(
                    onClickLabel = if (expanded) "收起媒体信息" else "展开媒体信息",
                    onClick = { expanded = !expanded },
                ).padding(horizontal = Dimens.pageHorizontal, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader("媒体信息", modifier = Modifier.weight(1f))
            Icon(
                AppIcons.ChevronDown,
                contentDescription = null,
                tint = palette.sub2,
                modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = 180f * disclosureProgress.value },
            )
        }
        DisclosureContent(expanded, disclosureProgress) {
            Column {
                // Two cards fill the width, as in the reference; a third and beyond (a release with
                // several audio tracks) scroll in from the right rather than shrinking the pair.
                BoxWithConstraints {
                    val cardWidth = (maxWidth - Dimens.pageHorizontal * 2 - 10.dp) / 2
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                        contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
                    ) {
                        version.video?.let { video ->
                            motionItem(key = "video") {
                                SpecCard(
                                    palette = cardPalette,
                                    icon = AppIcons.Play,
                                    title = "视频",
                                    width = cardWidth,
                                    rows =
                                        listOfNotNull(
                                            video.displayTitle?.let { "显示标题" to it },
                                            video.language?.let { "语言" to it },
                                            video.codec?.let { "编码" to it },
                                            video.resolutionLabel?.let { "分辨率" to it },
                                            video.frameRateLabel?.let { "帧率" to it },
                                            video.bitrateBps
                                                ?.takeIf { it > 0 }
                                                ?.let { "比特率" to "${it / 1_000_000} Mbps" },
                                            video.videoRange?.let { "动态范围" to it },
                                            video.interlaced?.let { "隔行扫描" to if (it) "是" else "否" },
                                            video.colorPrimaries?.let { "色彩原色" to it },
                                            video.colorSpace?.let { "色彩空间" to it },
                                            video.profile?.let { "配置" to it },
                                            video.level?.takeIf { it > 0 }?.let { "等级" to it.toInt().toString() },
                                            video.aspectRatio?.let { "长宽比" to it },
                                            video.bitDepth?.takeIf { it > 0 }?.let { "位深" to it.toString() },
                                        ),
                                )
                            }
                        }
                        motionItemsIndexed(version.audioTracks) { index, audio ->
                            SpecCard(
                                palette = cardPalette,
                                icon = AppIcons.Volume,
                                title = if (version.audioTracks.size > 1) "音频 ${index + 1}" else "音频",
                                width = cardWidth,
                                rows =
                                    listOfNotNull(
                                        audio.displayTitle?.let { "标题" to it },
                                        audio.language?.let { "语言" to it },
                                        audio.codec?.uppercase()?.let { "编码" to it },
                                        audio.profile?.let { "配置" to it },
                                        audio.bitrateLabel?.let { "比特率" to it },
                                        audio.channelLayout?.let { "布局" to it },
                                        audio.channelCount?.takeIf { it > 0 }?.let { "声道" to it.toString() },
                                        audio.sampleRateLabel?.let { "采样率" to it },
                                        audio.external?.let { "外部" to if (it) "是" else "否" },
                                        audio.default?.let { "默认" to if (it) "是" else "否" },
                                        audio.displayLanguage?.let { "显示语言" to it },
                                    ),
                            )
                        }
                    }
                }
                val footer =
                    listOfNotNull(
                        version.container?.uppercase(),
                        version.sizeLabel,
                        dateCreated,
                    )
                if (version.path != null || footer.isNotEmpty()) {
                    Column(
                        Modifier
                            .padding(top = Dimens.space.md)
                            .padding(horizontal = Dimens.pageHorizontal)
                            .fillMaxWidth()
                            .mediaInfoSurface(cardPalette)
                            .padding(horizontal = Dimens.space.md, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(Dimens.space.sm),
                    ) {
                        version.path?.let { path ->
                            Text(path, style = AppTypography.caption.regular, color = cardPalette.sub2)
                        }
                        if (footer.isNotEmpty()) {
                            Text(
                                footer.joinToString(" · "),
                                style = AppTypography.caption.medium,
                                color = cardPalette.sub2,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** These static readouts share a solid poster-tinted surface and its matching text colours. */
internal fun mediaInfoCardPalette(page: Palette): Palette {
    val tint = Color.White.copy(alpha = if (page.isDark) 0.06f else 0.36f)
    return resolveArtworkPagePalette(tint.compositeOver(page.background))
}

@Composable
private fun Modifier.mediaInfoSurface(palette: Palette): Modifier =
    flatGlass(AppShapes.card, palette.card2, palette.border)

/** One stream's specification, as a fixed-width card of label/value rows. */
@Composable
private fun SpecCard(
    palette: Palette,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    width: Dp,
    rows: List<Pair<String, String>>,
) {
    Column(
        Modifier
            .width(width)
            .mediaInfoSurface(palette)
            .padding(horizontal = 13.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = palette.sub, modifier = Modifier.size(13.dp))
            Text(title, style = AppTypography.body.strong, color = palette.text)
        }
        Spacer(Modifier.height(Dimens.space.md))
        rows.forEach { (label, value) ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Text(label, style = AppTypography.caption.regular, color = palette.sub2)
                Spacer(Modifier.width(Dimens.space.md))
                Text(
                    value,
                    style = AppTypography.caption.medium,
                    color = palette.body,
                    textAlign = TextAlign.End,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.detailValueReveal(value).weight(1f, fill = false),
                )
            }
        }
    }
}

/**
 * 版本 — which of the server's several files for this title plays.
 *
 * Only a picker now. It used to carry a 规格 summary as well, which 媒体信息 states in far
 * more detail a couple of sections further down; two accounts of the same file, one of them
 * partial, is worse than one.
 */
@Composable
internal fun VersionSection(
    versions: List<MediaVersion>,
    selectedId: String?,
    accent: Color,
    onSelect: (String) -> Unit,
    onTrial: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Nothing to choose between, nothing to show: 媒体信息 now spells the file out in full,
    // so a 规格 summary here would state the same facts twice, less completely.
    if (versions.size <= 1) return
    val selected = versions.firstOrNull { it.id == selectedId } ?: versions.first()
    var previous by androidx.compose.runtime.remember(
        versions,
    ) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    Column(modifier) {
        SectionHeader(
            title = "版本",
            modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
            actionLabel = "${versions.size} 个版本",
        )
        val evidence =
            listOfNotNull(
                selected.resolutionLabel,
                selected.videoCodec,
                selected.bitrateLabel,
                if (selected.supportsDirectPlay == true) "服务端支持直放" else "直放未验证",
                if (selected.subtitleTracks.isEmpty()) "未发现字幕" else "${selected.subtitleTracks.size} 条字幕",
            ).joinToString(" · ")
        Text(
            "当前版本 · $evidence",
            style = AppTypography.caption.medium,
            color = LocalPalette.current.sub,
            modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
        )
        Row(Modifier.padding(horizontal = Dimens.pageHorizontal)) {
            androidx.compose.material3.TextButton(onClick = onTrial) { Text("按当前进度试播", color = accent) }
            previous?.takeIf { it != selected.id }?.let { old ->
                androidx.compose.material3.TextButton(onClick = {
                    previous = selected.id
                    onSelect(old)
                }) {
                    Text("换回上一版", color = accent)
                }
            }
        }
        CinemaSelectionGroup(color = detailSelectionHighlight(accent), outline = AppShapes.card) {
            LazyRow(
                modifier = Modifier.selectableGroup(),
                contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            ) {
                motionItems(versions, key = { it.id }) { version ->
                    VersionCard(
                        version = version,
                        selected = version.id == selected.id,
                        accent = accent,
                        onSelect = {
                            if (version.id != selected.id) previous = selected.id
                            onSelect(version.id)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 音轨 / 字幕 — which track the player should open with.
 *
 * The player has had these pickers all along; what it has not had is a way to answer the
 * question *before* the film starts. A release with a 国语 and an 原声 track opens on
 * whichever the file marks default, and finding out it was the wrong one means hearing it,
 * pausing, and going two panels deep while the room waits.
 *
 * Selection travels as a language rather than a stream number — see [PlaybackTrackRequest] —
 * narrowed to one track when the file holds several of that language (see [TrackChoice]).
 * 默认 is a real choice and always present: it is the only one that says "I have no opinion",
 * and without it a picker that has been touched can never be untouched.
 */
@Composable
internal fun TrackSection(
    version: MediaVersion,
    audioLanguage: String?,
    audioOrdinal: Int?,
    subtitleLanguage: String?,
    subtitleOrdinal: Int?,
    accent: Color,
    onSelectAudio: (TrackChoice) -> Unit,
    onSelectSubtitle: (TrackChoice) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Dimens.space.lg)) {
        if (version.audioTracks.size > 1) {
            Column {
                SectionHeader("音轨", Modifier.padding(horizontal = Dimens.pageHorizontal))
                TrackChipRow(
                    options = remember(version) { audioTrackChoices(version) },
                    isSelected = { it.isSelected(audioLanguage, audioOrdinal) },
                    accent = accent,
                    onSelect = onSelectAudio,
                )
            }
        }
        if (version.subtitleTracks.isNotEmpty()) {
            Column {
                SectionHeader("字幕", Modifier.padding(horizontal = Dimens.pageHorizontal))
                TrackChipRow(
                    options = remember(version) { subtitleTrackChoices(version) },
                    isSelected = { it.isSelected(subtitleLanguage, subtitleOrdinal) },
                    accent = accent,
                    onSelect = onSelectSubtitle,
                )
            }
        }
    }
}

@Composable
private fun TrackChipRow(
    options: List<TrackChoice>,
    isSelected: (TrackChoice) -> Boolean,
    accent: Color,
    onSelect: (TrackChoice) -> Unit,
) {
    val palette = LocalPalette.current
    val stateColors = detailStateColors(accent, palette.background, palette.isDark)
    CinemaSelectionGroup(color = detailSelectionHighlight(accent), outline = AppShapes.chip) {
        LazyRow(
            modifier = Modifier.selectableGroup(),
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
        ) {
            // Positional keys on purpose: a file can carry two tracks the server tags with the
            // same language, so the value is not unique and cannot be one.
            motionItemsIndexed(options) { index, option ->
                val active = isSelected(option)
                val optionFocus = rememberTouchTargetFocus(AppShapes.chip)
                Text(
                    option.label,
                    style = AppTypography.body.medium,
                    color = if (active) stateColors.foreground else palette.body,
                    maxLines = 1,
                    modifier =
                        Modifier
                            // Match 外部链接: the same lifted liquid-glass body in both themes.
                            // Selection changes only the text and one solid-colour edge.
                            .pressable(
                                focusShape = optionFocus,
                                role = Role.RadioButton,
                                onClickLabel = "选择${option.label}",
                                onClick = { onSelect(option) },
                            ).semantics { this.selected = active }
                            .touchTarget(focus = optionFocus)
                            .shadow(GlassLift.control, AppShapes.chip)
                            .liquidGlass(
                                shape = AppShapes.chip,
                                fill =
                                    if (palette.isDark) {
                                        Color.White.copy(alpha = 0.075f)
                                    } else {
                                        Color.White.copy(alpha = 0.20f)
                                    },
                                border = if (active) Color.Transparent else palette.border.copy(alpha = 0.55f),
                                sheen = 0.7f,
                            ).cinemaSelectionTarget(index, active)
                            .detailValueReveal(option.label)
                            .padding(horizontal = Dimens.space.md, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun VersionCard(
    version: MediaVersion,
    selected: Boolean,
    accent: Color,
    onSelect: () -> Unit,
) {
    val palette = LocalPalette.current
    val stateColors = detailStateColors(accent, palette.background, palette.isDark)
    val specBadges = remember(version) { version.toSpecBadges() }
    val badgeTint = if (selected) stateColors.onPage else palette.sub
    Column(
        Modifier
            .width(172.dp)
            .pressable(
                role = Role.RadioButton,
                onClickLabel = "选择${version.name}版本",
                onClick = onSelect,
            ).semantics { this.selected = selected }
            .solidGlass(
                shape = AppShapes.card,
                fill =
                    if (selected) {
                        stateColors.surface
                    } else if (palette.isDark) {
                        Color.White.copy(alpha = 0.06f)
                    } else {
                        Color.White.copy(alpha = 0.28f)
                    },
                border = if (selected) Color.Transparent else palette.border.copy(alpha = 0.55f),
            ).cinemaSelectionTarget(version.id, selected)
            .padding(horizontal = Dimens.space.md, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(Dimens.space.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                version.name,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Icon(
                    AppIcons.Check,
                    contentDescription = "当前版本",
                    tint = stateColors.foreground,
                    modifier = Modifier.size(13.dp),
                )
            }
        }
        if (specBadges.isNotEmpty()) {
            MediaSpecBadgeRow(
                badges = specBadges,
                tint = badgeTint,
                modifier = Modifier.fillMaxWidth().focusProperties { canFocus = false },
            )
        } else {
            Text(
                version.qualityLabel,
                style = AppTypography.caption.medium,
                color = badgeTint,
                maxLines = 1,
            )
        }
        Text(
            listOfNotNull(version.sizeLabel, version.bitrateLabel).joinToString(" · "),
            style = AppTypography.caption.regular,
            color = palette.sub2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun SourceSection(
    sources: List<ServerSource>,
    pendingSource: Pair<String, String>?,
    selectedServerId: String?,
    selectedItemId: String?,
    accent: Color,
    onSelect: (serverId: String, itemId: String) -> Unit,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier,
    presentation: SourceSelectionPresentation? = null,
    sourceHealth: Map<String, ServerHealth> = emptyMap(),
    loading: Boolean = false,
    onRetry: () -> Unit = {},
) {
    val palette = LocalPalette.current
    // Order is the caller's: it ranks on what each server holds, before the selected entry is
    // restated in terms of the chosen version. Filtering preserves it.
    val availableSources =
        remember(sources) {
            sources.filter { it.reachable && it.source != null && it.itemId != null }
        }
    Column(modifier) {
        val only = availableSources.singleOrNull()
        if (only != null && only.serverId == selectedServerId && only.itemId == selectedItemId) {
            val summary =
                listOfNotNull(only.serverName, only.source?.quality)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.pageHorizontal)
                    .pressable(onClickLabel = "查看播放来源及规格", onClick = onSeeAll)
                    .heightIn(min = 48.dp)
                    .padding(vertical = Dimens.space.sm),
                horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    summary,
                    style = AppTypography.body.medium,
                    color = palette.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("查看规格", style = AppTypography.caption.strong, color = accent)
            }
            return@Column
        }
        SectionHeader(
            title = if (availableSources.size > 1) "资源比较" else "播放来源",
            modifier = Modifier.padding(horizontal = Dimens.pageHorizontal),
            actionLabel = if (availableSources.size > 1) "全部 · ${availableSources.size}" else null,
            onAction = onSeeAll,
        )
        if (loading && availableSources.isEmpty()) {
            SourceSkeletonRow()
            return@Column
        }
        if (availableSources.isEmpty()) {
            Text(
                "暂无可比较的版本，点击重试",
                style = AppTypography.caption.regular,
                color = palette.sub2,
                modifier =
                    Modifier
                        .padding(
                            horizontal = Dimens.pageHorizontal,
                        ).pressable(enabled = !loading, onClick = onRetry)
                        .padding(vertical = Dimens.space.md),
            )
        }
        // The best copy is called out, because that is the question the row exists to answer:
        // given the same title on two servers, which one is the better one. It is the first
        // entry by construction — the caller ranked them — and saying so beats making the
        // reader infer it from the order.
        val bestServerId =
            presentation?.recommendedServerId
                ?: remember(availableSources) {
                    availableSources
                        .firstOrNull()
                        ?.takeIf { availableSources.size > 1 && it.source?.hasQualityEvidence() == true }
                        ?.serverId
                }
        BoxWithConstraints {
            val cardWidth = ((maxWidth - Dimens.pageHorizontal * 2) * 0.66f).coerceAtMost(320.dp)
            CinemaSelectionGroup(color = detailSelectionHighlight(accent), outline = AppShapes.card) {
                LazyRow(
                    modifier = Modifier.selectableGroup(),
                    contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
                ) {
                    motionItemsIndexed(
                        availableSources,
                        key = { _, entry -> "source-${entry.serverId}-${entry.itemId}" },
                    ) { _, entry ->
                        SourceCard(
                            entry = entry,
                            pendingSource = pendingSource,
                            selected =
                                entry.serverId == selectedServerId &&
                                    entry.itemId == selectedItemId,
                            accent = accent,
                            best =
                                if (presentation !=
                                    null
                                ) {
                                    entry.serverId == presentation.recommendedServerId &&
                                        entry.itemId == presentation.recommendedItemId
                                } else {
                                    entry.serverId == bestServerId
                                },
                            health = sourceHealth[entry.serverId],
                            width = cardWidth,
                            onSelect = { entry.itemId?.let { onSelect(entry.serverId, it) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceSkeletonRow() {
    val palette = LocalPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth().skeletonSweep()) {
        val cardWidth = ((maxWidth - Dimens.pageHorizontal * 2) * 0.66f).coerceAtMost(320.dp)
        LazyRow(
            contentPadding = PaddingValues(horizontal = Dimens.pageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.md),
            userScrollEnabled = false,
        ) {
            items(2) { index ->
                val phase = SKELETON_PHASE_STEP_MS * (index + 1)
                Column(
                    Modifier
                        .width(cardWidth)
                        .solidGlass(
                            shape = AppShapes.card,
                            fill =
                                if (palette.isDark) {
                                    Color.White.copy(alpha = 0.055f)
                                } else {
                                    Color.White.copy(alpha = 0.24f)
                                },
                            border = palette.border.copy(alpha = 0.45f),
                        ).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkeletonBlock(Modifier.size(22.dp), shape = CircleShape, phaseMs = phase)
                        SkeletonBlock(
                            Modifier.fillMaxWidth(0.68f).height(13.dp),
                            shape = AppShapes.thumb,
                            phaseMs = phase + SKELETON_PHASE_STEP_MS,
                        )
                    }
                    SkeletonBlock(
                        Modifier.fillMaxWidth(0.85f).height(12.dp),
                        shape = AppShapes.thumb,
                        phaseMs = phase + SKELETON_PHASE_STEP_MS * 2,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SkeletonBlock(
                            Modifier.width(48.dp).height(10.dp),
                            shape = AppShapes.thumb,
                            phaseMs = phase + SKELETON_PHASE_STEP_MS * 3,
                        )
                        SkeletonBlock(
                            Modifier.width(42.dp).height(10.dp),
                            shape = AppShapes.thumb,
                            phaseMs = phase + SKELETON_PHASE_STEP_MS * 3,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceCard(
    entry: ServerSource,
    pendingSource: Pair<String, String>?,
    selected: Boolean,
    accent: Color,
    best: Boolean,
    health: ServerHealth? = null,
    width: Dp,
    onSelect: () -> Unit,
) {
    val palette = LocalPalette.current
    val stateColors = detailStateColors(accent, palette.background, palette.isDark)
    val sourceKey = entry.serverId to entry.itemId
    val highlighted = pendingSource?.let { it == sourceKey } ?: selected
    val source = entry.source
    val specBadges =
        if (LocalMediaSpecBadgesVisible.current) {
            remember(source) {
                source?.toSpecBadges().orEmpty()
            }
        } else {
            emptyList()
        }
    val badgeTint = if (selected) stateColors.onPage else palette.sub
    Column(
        Modifier
            .width(width)
            .pressable(
                role = Role.RadioButton,
                onClickLabel = "选择${entry.serverName}资源",
                onClick = onSelect,
            ).semantics {
                this.selected = selected
                if (pendingSource == sourceKey) stateDescription = "正在切换资源"
            }.solidGlass(
                shape = AppShapes.card,
                fill =
                    if (selected) {
                        stateColors.surface
                    } else if (palette.isDark) {
                        Color.White.copy(alpha = 0.055f)
                    } else {
                        Color.White.copy(alpha = 0.24f)
                    },
                border = if (highlighted) Color.Transparent else palette.border.copy(alpha = 0.55f),
            ).cinemaSelectionTarget(
                sourceKey,
                highlighted,
            ).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(serverTint(entry.serverId)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    entry.serverName.take(1).uppercase(),
                    style = AppTypography.caption.strong,
                    color = contentColorForSurface(serverTint(entry.serverId)),
                )
            }
            Text(
                entry.serverName,
                style = AppTypography.body.strong,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (best) {
                RecommendBadge()
            }
        }
        if (specBadges.isNotEmpty()) {
            MediaSpecBadgeRow(
                badges = specBadges,
                tint = badgeTint,
                modifier = Modifier.fillMaxWidth().focusProperties { canFocus = false },
            )
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CountChip(AppIcons.Volume, source?.audioTrackCount ?: 0)
                CountChip(AppIcons.Subtitle, source?.subtitleTrackCount ?: 0)
                Spacer(Modifier.weight(1f))
                source?.quality?.takeIf { it.isNotBlank() }?.let { quality ->
                    val chipSurface =
                        if (selected) {
                            stateColors.iconSurface.copy(alpha = 1f)
                        } else {
                            palette.card3.compositeOver(palette.background)
                        }
                    Text(
                        quality,
                        style = AppTypography.caption.strong,
                        color = contentColorForSurface(chipSurface),
                        maxLines = 1,
                        modifier =
                            Modifier
                                .clip(AppShapes.chip)
                                .background(chipSurface)
                                .padding(horizontal = Dimens.space.sm, vertical = 2.dp),
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val latencyMs = health?.latencyMs
            if (latencyMs != null) {
                Text(
                    listOfNotNull(source?.size, source?.bitrate)
                        .joinToString(" · ")
                        .ifBlank { "—" },
                    style = AppTypography.caption.strong,
                    color = palette.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val dotColor =
                    when (health.latencySeverity) {
                        LatencySeverity.Stable -> palette.success
                        LatencySeverity.Slow -> palette.warning
                        LatencySeverity.Unstable -> palette.error
                        LatencySeverity.Unknown -> palette.sub2
                    }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Dimens.space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(dotColor))
                    Text(
                        "${latencyMs}ms",
                        modifier = Modifier.widthIn(min = 50.dp).detailValueReveal(latencyMs.toString()),
                        textAlign = TextAlign.End,
                        style = AppTypography.caption.medium.copy(fontFeatureSettings = "tnum"),
                        color = palette.sub,
                        maxLines = 1,
                    )
                }
            } else {
                Text(
                    source?.size ?: "—",
                    style = AppTypography.caption.strong,
                    color = palette.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.weight(1f))
                Text(
                    source?.bitrate ?: "—",
                    style = AppTypography.caption.strong,
                    color = palette.body,
                    maxLines = 1,
                )
            }
        }
    }
}

/** `♪ 2` — a stream count small enough to sit three-to-a-row on a half-width card. */
@Composable
private fun CountChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    count: Int,
) {
    val palette = LocalPalette.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = palette.sub2, modifier = Modifier.size(11.dp))
        Text(count.toString(), style = AppTypography.caption.strong, color = palette.sub2)
    }
}

/**
 * A stable colour per server, so the same library keeps the same tile wherever it appears.
 * Derived from the id rather than stored: servers are added and removed, and a palette
 * index would drift every time the list changed.
 */
internal fun serverTint(serverId: String): Color {
    val palette = DecorativeTints.ramp
    val index = (serverId.hashCode().toLong() and 0xFFFFFFFFL) % palette.size
    return palette[index.toInt()]
}
