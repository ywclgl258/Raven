package com.raven.app.core.designsystem.component

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenMenuReveal
import kotlinx.coroutines.delay

/** Initial hover/trigger delay for the first tooltip in a group; relayed siblings appear instantly. */
const val RAVEN_TOOLTIP_INITIAL_DELAY_MS: Long = 350L

/** Window after closing a tooltip during which sibling tooltips relay without delay or entrance animation. */
const val RAVEN_TOOLTIP_RELAY_WINDOW_MS: Long = 400L

/** Coordinates instant relay across adjacent [RavenTooltip] instances within one [RavenTooltipGroup]. */
class RavenTooltipGroupState(private val nowMs: () -> Long = System::currentTimeMillis) {
    private var lastClosedAtMs: Long = Long.MIN_VALUE

    fun shouldRelayInstantly(): Boolean {
        val last = lastClosedAtMs
        if (last == Long.MIN_VALUE) return false
        return (nowMs() - last) in 0L..RAVEN_TOOLTIP_RELAY_WINDOW_MS
    }

    fun markClosed() {
        lastClosedAtMs = nowMs()
    }
}

val LocalRavenTooltipGroup = staticCompositionLocalOf<RavenTooltipGroupState?> { null }

/** Groups neighboring tooltips so the first enters gently and subsequent ones relay instantaneously. */
@Composable
fun RavenTooltipGroup(content: @Composable () -> Unit) {
    val state = remember { RavenTooltipGroupState() }
    CompositionLocalProvider(LocalRavenTooltipGroup provides state, content = content)
}

/** v4.0 tooltip: <=2 lines, Esc dismissible, Regular(THICK) glass, origin reveal, instant sibling relay. */
@Composable
fun RavenTooltip(
    text: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    origin: TransformOrigin = TransformOrigin(0f, 1f),
    delayMillis: Long = 0L,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val group = LocalRavenTooltipGroup.current
    val instantRelay = remember(group) { group?.shouldRelayInstantly() == true }
    var visible by remember(delayMillis, instantRelay) { mutableStateOf(instantRelay || delayMillis <= 0L) }
    LaunchedEffect(delayMillis, instantRelay) {
        if (!visible) {
            delay(delayMillis)
            visible = true
        }
    }
    DisposableEffect(group) {
        onDispose { group?.markClosed() }
    }
    if (!visible) return
    val revealModifier = if (motionReduced || instantRelay) Modifier else Modifier.ravenMenuReveal(origin)
    Popup(
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        RavenGlassSurface(
            modifier = modifier
                .then(revealModifier)
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                        onDismissRequest()
                        true
                    } else {
                        false
                    }
                },
            variant = RavenGlassVariant.Regular,
            tier = RavenMaterialTier.THICK,
            shape = RavenShapes.SmallShape,
            borderColor = colors.lightRimTop,
            borderWidth = 0.75.dp,
            refractionCornerRadius = RavenShapes.SmallRadius,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = colors.inkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}
