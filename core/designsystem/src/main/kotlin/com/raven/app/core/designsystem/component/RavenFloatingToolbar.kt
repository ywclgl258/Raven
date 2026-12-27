package com.raven.app.core.designsystem.component

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenGlassSurface
import com.raven.app.core.designsystem.theme.RavenGlassVariant
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.RavenTabularTextStyle

/**
 * Single action item displayed inside [RavenFloatingToolbar].
 */
@Immutable
data class RavenToolbarAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val contentDescription: String = label,
    val onClick: () -> Unit,
)

/**
 * Floating frosted pill toolbar (`RavenFrostedBox` + `PillShape` + `LightRimTop` + `>= 48dp` actions)
 * designed for batch library organization, quick floating controls, and selection action bars.
 */
@Composable
fun RavenFloatingToolbar(
    actions: List<RavenToolbarAction>,
    modifier: Modifier = Modifier,
    selectedCount: Int? = null,
    onClearSelection: (() -> Unit)? = null,
    showLabels: Boolean = true,
) {
    val colors = LocalRavenColors.current
    val placement = if (onClearSelection != null || selectedCount != null) {
        modifier
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(bottom = LocalRavenSnackbarBottomClearance.current)
    } else modifier
    RavenFloatingToolbar(modifier = placement) {
        if (selectedCount != null || onClearSelection != null) {
            Row(
                modifier = Modifier
                    .clip(RavenShapes.PillShape)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(colors.crimson.copy(alpha = 0.20f), colors.crimson.copy(alpha = 0.12f)),
                        ),
                    )
                    .border(0.5.dp, colors.crimson.copy(alpha = 0.36f), RavenShapes.PillShape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if ((selectedCount ?: 0) > 0) "已选 $selectedCount" else "选择模式",
                    style = RavenTabularTextStyle.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.crimson,
                    maxLines = 1,
                )
            }
            if (onClearSelection != null) {
                // Always visible in selection mode — including when nothing is selected — so the
                // user is never stuck with only a hidden/system-back way out.
                RavenTextButton(
                    text = "退出",
                    onClick = onClearSelection,
                    size = RavenButtonSize.Small,
                    tone = RavenTextButtonTone.Neutral,
                    leadingIcon = RavenIcons.Outlined.Close,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("selection_exit_button"),
                )
            }
            Box(
                modifier = Modifier
                    .width(0.5.dp)
                    .height(22.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, colors.lightRimTop, Color.Transparent),
                        ),
                    ),
            )
        }

        actions.forEach { action -> RavenFloatingToolbarAction(action, showLabels) }
    }
}

private const val FloatingToolbarEnterDamping = 0.76f
private const val FloatingToolbarEnterStiffness = 460f
private const val FloatingToolbarResizeDamping = 0.84f
private const val FloatingToolbarResizeStiffness = 420f

/**
 * Slot-based floating frosted pill toolbar built on [RavenFrostedBox] with [RavenShapes.PillShape]
 * and [com.raven.app.core.designsystem.theme.RavenColors.LightRimTop] specular rim.
 *
 * Uses buoyant spring entrance and spring-driven [animateContentSize] when selection badges or
 * action sets change, honoring [LocalMotionReduced] with instant transitions.
 */
@Composable
fun RavenFloatingToolbar(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val motionReduced = LocalMotionReduced.current
    val enterProgress = remember(motionReduced) { Animatable(if (motionReduced) 1f else 0f) }

    LaunchedEffect(motionReduced) {
        if (motionReduced) {
            enterProgress.snapTo(1f)
        } else {
            enterProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(
                    dampingRatio = FloatingToolbarEnterDamping,
                    stiffness = FloatingToolbarEnterStiffness,
                    visibilityThreshold = 0.001f,
                ),
            )
        }
    }

    RavenGlassSurface(
        modifier = modifier
            .testTag("raven_floating_toolbar")
            .ravenMotionFrameRate(active = !motionReduced && enterProgress.isRunning, withLayer = false)
            .graphicsLayer {
                val p = enterProgress.value
                alpha = p.coerceIn(0f, 1f)
                val scale = 0.90f + 0.10f * p
                scaleX = scale
                scaleY = scale
                translationY = (1f - p) * 14.dp.toPx()
            },
        variant = RavenGlassVariant.Clear,
        tier = RavenMaterialTier.THIN,
        shape = RavenShapes.PillShape,
        borderColor = colors.lightRimTop,
        borderWidth = 0.65.dp,
        contentAlignment = Alignment.Center,
        refractionCornerRadius = 64.dp,
    ) {
        Row(
            modifier = Modifier
                .animateContentSize(
                    animationSpec = if (motionReduced) {
                        snap()
                    } else {
                        spring(
                            dampingRatio = FloatingToolbarResizeDamping,
                            stiffness = FloatingToolbarResizeStiffness,
                        )
                    },
                )
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}
