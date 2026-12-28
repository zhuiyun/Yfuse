package com.yfuse.feature.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.yfuse.core.designsystem.Dimens
import com.yfuse.core.designsystem.OverlayActionRow

internal class SourceAction(
    val title: String,
    val detail: String,
    val onClick: () -> Unit,
)

/** Show only supported source types, using the same list and wide layout on all screens. */
@Composable
internal fun SourceActionGrid(
    actions: List<SourceAction>,
    wide: Boolean,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
        actions.chunked(if (wide) 2 else 1).forEach { options ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.space.sm)) {
                options.forEach { option ->
                    OverlayActionRow(
                        label = option.title,
                        description = option.detail,
                        modifier = Modifier.weight(1f),
                        onClick = option.onClick,
                    )
                }
            }
        }
    }
}
