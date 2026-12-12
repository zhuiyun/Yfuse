package com.yfuse.feature.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yfuse.core.data.EditableMetadata
import com.yfuse.core.data.MetadataArtwork
import com.yfuse.core.data.MetadataDraft
import com.yfuse.core.data.MetadataEditorService
import com.yfuse.core.data.plexArtworkTag
import com.yfuse.core.designsystem.AppShapes
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.ConfirmDialog
import com.yfuse.core.designsystem.ExclusiveUiOperation
import com.yfuse.core.designsystem.FallbackImage
import com.yfuse.core.designsystem.GlassDialog
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.OperationFeedback
import com.yfuse.core.designsystem.OperationTone
import com.yfuse.core.designsystem.OverlayActionRow
import com.yfuse.core.designsystem.OverlayHeader
import com.yfuse.core.designsystem.flatGlass
import com.yfuse.core.designsystem.overlayDismiss
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.returnLocator
import com.yfuse.core.model.MediaServerKind
import com.yfuse.core.model.SavedServer
import com.yfuse.core.network.EmbyError
import com.yfuse.core.network.EmbyErrorException
import com.yfuse.core.network.EmbyImages
import com.yfuse.core.network.toUserMessage
import io.ktor.client.plugins.ResponseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException
import org.koin.core.context.GlobalContext
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun MetadataEditorDialog(
    server: SavedServer,
    itemId: String,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val service = remember { GlobalContext.get().get<MetadataEditorService>() }
    var original by remember(server.id, itemId) { mutableStateOf<EditableMetadata?>(null) }
    var draft by remember(server.id, itemId) { mutableStateOf(MetadataDraft("", "")) }
    // The restored text is bound to both the item and its original fields. No server token,
    // raw server response or pending image is ever placed in saved instance state.
    var savedText by rememberSaveable(server.id, itemId) { mutableStateOf<ArrayList<String>?>(null) }
    var conflict by remember { mutableStateOf(false) }

    fun edit(value: MetadataDraft) {
        draft = value
        val base = original?.draft ?: return
        savedText =
            if (value == base) {
                null
            } else {
                arrayListOf(
                    server.id,
                    itemId,
                    base.title,
                    base.overview,
                    base.tmdbId,
                    value.title,
                    value.overview,
                    value.tmdbId,
                )
            }
    }
    var images by remember { mutableStateOf<List<MetadataArtwork>?>(null) }
    var selected by remember { mutableStateOf<MetadataArtwork?>(null) }
    val work = remember(server.id, itemId) { ExclusiveUiOperation() }
    val busy = work.busy
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()

    suspend fun operation(block: suspend () -> Unit) {
        error = null
        notice = null
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.metadataEditorMessage()
        }
    }
    LaunchedEffect(server.id, itemId, reload) {
        work.launch(this, "正在读取元数据…") {
            operation {
                val loaded = service.load(server, itemId)
                original = loaded
                val saved = savedText?.takeIf { it.size == 8 && it[0] == server.id && it[1] == itemId }
                conflict = saved != null && loaded.draft != MetadataDraft(saved[2], saved[3], saved[4])
                draft = if (saved == null || conflict) loaded.draft else MetadataDraft(saved[5], saved[6], saved[7])
            }
        }
    }
    // Keep edited text and unapplied images until the person confirms discarding them.
    val editing = original?.let { draft != it.draft } == true
    // Nor something the scrim, back or 关闭 should drop unasked — a picked, unapplied image included.
    val unsaved = savedText != null || editing || conflict || selected != null
    var confirmDiscard by remember { mutableStateOf(false) }
    GlassDialog(
        onDismiss = onDismiss,
        dismissEnabled = !busy,
        confirmDismiss = {
            if (unsaved) confirmDiscard = true
            !unsaved
        },
    ) {
        val palette = LocalPalette.current
        OverlayHeader("编辑元数据", "修改将保存到 ${server.serverName}，需要服务器编辑权限")
        if (conflict) {
            OperationFeedback("服务器内容已更新，请选择要继续编辑的版本。", OperationTone.Error)
            OverlayActionRow("使用服务器版本", {
                conflict = false
                savedText = null
            })
            OverlayActionRow("恢复本机草稿", {
                savedText?.let { edit(MetadataDraft(it[5], it[6], it[7])) }
                conflict = false
            })
        } else if (original != null) {
            MetadataField("标题", draft.title, 500, true, busy) { edit(draft.copy(title = it)) }
            MetadataField("简介", draft.overview, 20_000, false, busy) { edit(draft.copy(overview = it)) }
            if (server.kind != MediaServerKind.Plex) {
                MetadataField("TMDB ID", draft.tmdbId, 20, true, busy) { edit(draft.copy(tmdbId = it)) }
            }
            OverlayActionRow("保存文字信息", {
                val before = original
                if (!busy && before != null) {
                    work.launch(scope, "正在保存文字信息…") {
                        operation {
                            service.save(server, before, draft)
                            // The write succeeded even if a later read fails. Refresh the detail now.
                            onChanged()
                            draft = draft.copy(title = draft.title.trim())
                            original = before.copy(draft = draft)
                            savedText = null
                            notice = "文字信息已保存"
                        }
                    }
                }
            })
            listOf("Primary" to "选择海报", "Backdrop" to "选择背景图").forEach { (type, title) ->
                OverlayActionRow(title, {
                    if (!busy) {
                        work.launch(scope, "正在读取可选图片…") {
                            operation {
                                images = service.artwork(server, itemId, type)
                                selected =
                                    null
                            }
                        }
                    }
                })
            }
            images?.let { candidates ->
                if (candidates.isEmpty()) Text("服务器暂无可选图片", style = AppTypography.caption.regular, color = palette.sub)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(candidates, key = { it.url }) { artwork ->
                        val preview =
                            if (server.kind == MediaServerKind.Plex) {
                                EmbyImages.primary(
                                    server.baseUrl,
                                    itemId,
                                    artwork.preview.plexArtworkTag(),
                                    240,
                                    server.accessToken,
                                )
                            } else {
                                artwork.preview
                            }
                        Column(
                            Modifier
                                .width(if (artwork.type == "Primary") 110.dp else 190.dp)
                                .pressable(enabled = !busy, onClick = { selected = artwork })
                                .returnLocator(selected == artwork)
                                .flatGlass(
                                    AppShapes.card,
                                    palette.card2,
                                    palette.border,
                                ).detailSelectionOutline(selected == artwork)
                                .padding(6.dp),
                        ) {
                            FallbackImage(listOf(preview), artwork.label, Modifier.fillMaxWidth().height(145.dp))
                            Text(
                                if (selected == artwork) "已选 · ${artwork.label}" else artwork.label,
                                style = AppTypography.caption.regular,
                                color = palette.text,
                                maxLines = 1,
                            )
                        }
                    }
                }
                selected?.let { artwork ->
                    OverlayActionRow("应用所选图片", {
                        if (!busy) {
                            work.launch(scope, "正在应用所选图片…") {
                                operation {
                                    service.selectArtwork(server, itemId, artwork)
                                    onChanged()
                                    selected = null
                                    notice = "图片已更新"
                                }
                            }
                        }
                    })
                }
            }
        } else if (!busy) {
            OverlayActionRow("重新读取", { reload += 1 })
        }
        if (busy) OperationFeedback(work.label.orEmpty(), OperationTone.Working)
        error?.let { OperationFeedback(it, OperationTone.Error) }
        notice?.let { OperationFeedback(it, OperationTone.Success) }
        OverlayActionRow("关闭", overlayDismiss(onDismiss))

        // Opened from inside the editor, so it belongs to this dialog rather than to its owner.
        if (confirmDiscard) {
            ConfirmDialog(
                title = "放弃更改？",
                message = if (savedText != null || editing || conflict) "修改的文字信息还没有保存。" else "选中的图片还没有应用。",
                confirmLabel = "放弃",
                dismissLabel = "继续编辑",
                destructive = true,
                onConfirm = {
                    confirmDiscard = false
                    onDismiss()
                },
                onDismiss = { confirmDiscard = false },
            )
        }
    }
}

/**
 * A failure in words that point at its cause. Order matters: Ktor's ResponseException is an
 * IllegalStateException whose message is the raw response, and a SerializationException is an
 * IllegalArgumentException; only the service's own require / check wording is meant to be read.
 */
private fun Throwable.metadataEditorMessage(): String =
    when (this) {
        is ResponseException -> metadataEditorHttpMessage(response.status.value)
        // Already classified by the client, as when a server that refused this session cools down.
        is EmbyErrorException -> toUserMessage("操作失败，请稍后重试")
        is IOException -> EmbyError.Network.toUserMessage()
        is SerializationException -> "服务器返回的内容无法识别，请稍后重试"
        is IllegalArgumentException, is IllegalStateException -> message ?: "操作失败，请稍后重试"
        else -> "操作失败，请稍后重试"
    }

/**
 * Only a 401 or 403 says this account may not edit. Every failure used to be reported that way,
 * which sent people to their server's user settings over a missing item or a server error.
 */
internal fun metadataEditorHttpMessage(status: Int): String =
    when (status) {
        401, 403 -> "操作失败，请检查服务器编辑权限后重试"
        404, 410 -> EmbyError.NotFound.toUserMessage()
        in 500..599 -> EmbyError.Server(status).toUserMessage()
        else -> "操作失败（HTTP $status），请稍后重试"
    }

@Composable
private fun MetadataField(
    label: String,
    value: String,
    limit: Int,
    singleLine: Boolean,
    busy: Boolean,
    onChange: (String) -> Unit,
) {
    val palette = LocalPalette.current
    Text(label, style = AppTypography.caption.strong, color = palette.sub)
    BasicTextField(
        value,
        { onChange(it.take(limit)) },
        enabled = !busy,
        textStyle = AppTypography.body.medium.copy(color = palette.text),
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 6,
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics { contentDescription = label }
                .flatGlass(AppShapes.card, palette.card2, palette.border)
                .padding(12.dp),
    )
}
