package com.yfuse.feature.widgets

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yfuse.core.designsystem.AppIcons
import com.yfuse.core.designsystem.AppTypography
import com.yfuse.core.designsystem.LocalPalette
import com.yfuse.core.designsystem.ThemeIcon
import com.yfuse.core.designsystem.pressable
import com.yfuse.core.designsystem.ThemeText as Text

@Composable
internal fun WidgetPageHeader(
    title: String,
    canChoose: Boolean,
    onChoose: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(
                Modifier.defaultMinSize(minHeight = 48.dp).pressable(
                    enabled = canChoose,
                    onClick = onChoose,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    title,
                    Modifier.weight(1f, fill = false).semantics { heading() },
                    color = palette.text,
                    style = AppTypography.hero.strong,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (canChoose) {
                    ThemeIcon(
                        AppIcons.ChevronDown,
                        "切换页面",
                        modifier = Modifier.padding(start = 8.dp).size(18.dp),
                        tint = palette.sub2,
                    )
                }
            }
        }
        WidgetHomeAction(AppIcons.Edit, "编辑首页", onEdit, label = "编辑")
    }
}
