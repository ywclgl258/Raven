package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.rememberRavenWindowWidthDp

/**
 * Adaptive popover: renders an anchored obsidian popup on medium/expanded/desktop viewports
 * (`>= 600dp`) and automatically degrades to [RavenBottomSheet] on compact widths (`< 600dp`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RavenPopover(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    offset: IntOffset = IntOffset(0, 8),
    anchor: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val windowWidthDp = rememberRavenWindowWidthDp()
    val useSheet = shouldDegradeOverlayToSheet(windowWidthDp)

    Box(modifier = modifier) {
        anchor()
        if (expanded) {
            if (useSheet) {
                RavenBottomSheet(
                    onDismissRequest = onDismissRequest,
                    title = title,
                    content = content,
                )
            } else {
                AnchoredPopoverPopup(
                    title = title,
                    offset = offset,
                    onDismissRequest = onDismissRequest,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun AnchoredPopoverPopup(
    title: String?,
    offset: IntOffset,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val containerColor = if (reduceTransparency) colors.frostedFallbackScrim else colors.surface2
    val rimBrush = Brush.verticalGradient(listOf(colors.lightRimTop, colors.lightRimBottom))

    Popup(
        alignment = Alignment.BottomStart,
        offset = offset,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
        ),
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 200.dp, max = 360.dp)
                .clip(RavenShapes.CardShape)
                .background(containerColor)
                .border(0.75.dp, rimBrush, RavenShapes.CardShape)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismissRequest()
                        true
                    } else {
                        false
                    }
                }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
            }
            content()
        }
    }
}
