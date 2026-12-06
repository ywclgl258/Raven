package com.raven.app.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import kotlinx.coroutines.delay

/** Default WCAG 1.4.13 auto-dismiss duration for non-interactive tooltips (`4000ms`). */
const val RAVEN_TOOLTIP_AUTO_DISMISS_MS: Long = 4_000L

/**
 * Non-interactive Dark Obsidian tooltip (`<= 2` lines, `4000ms` auto-dismiss, Escape key dismiss,
 * WCAG 1.4.13 compliant). Never embeds clickable controls.
 */
@Composable
fun RavenTooltip(
    visible: Boolean,
    text: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    autoDismissMillis: Long = RAVEN_TOOLTIP_AUTO_DISMISS_MS,
    offset: IntOffset = IntOffset(0, -12),
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val latestDismiss by rememberUpdatedState(onDismissRequest)

    LaunchedEffect(visible, text, autoDismissMillis) {
        if (visible && autoDismissMillis > 0L) {
            delay(autoDismissMillis)
            latestDismiss()
        }
    }

    Box(
        modifier = modifier.onPreviewKeyEvent { event ->
            if (visible && event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                latestDismiss()
                true
            } else {
                false
            }
        },
    ) {
        content()
        if (visible && text.isNotBlank()) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = offset,
                onDismissRequest = onDismissRequest,
                properties = PopupProperties(
                    focusable = false,
                    dismissOnBackPress = true,
                    dismissOnClickOutside = true,
                ),
            ) {
                Box(
                    modifier = Modifier
                        .widthIn(max = 260.dp)
                        .clip(RavenShapes.SmallShape)
                        .background(colors.surface3)
                        .border(0.5.dp, colors.rimHighlight, RavenShapes.SmallShape)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = text,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.inkPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
