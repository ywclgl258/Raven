package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.LocalRavenFeedback
import com.raven.app.core.designsystem.theme.LocalReduceTransparency
import com.raven.app.core.designsystem.theme.RavenElevationLevel
import com.raven.app.core.designsystem.theme.RavenFeedbackEffect
import com.raven.app.core.designsystem.theme.RavenLayout
import com.raven.app.core.designsystem.theme.RavenMaterialTier
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenElevation
import com.raven.app.core.designsystem.theme.ravenFrostedBackdropLayer
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize

/** Centered modal with adaptive width, a viewport height cap, and optional Escape dismissal. */
@Composable
fun RavenDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnScrimClick: Boolean = true,
    dismissOnBackPress: Boolean = true,
    secure: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val reduceTransparency = LocalReduceTransparency.current
    val motionReduced = LocalMotionReduced.current
    val windowSize = rememberRavenWindowSize()
    val dialogWidth = RavenLayout.computeDialogWidth(windowSize.widthDp)
    val maxHeight = (windowSize.heightDp * RavenLayout.DIALOG_MAX_HEIGHT_FRACTION).dp
    val enterProgress = remember { Animatable(if (motionReduced) 1f else 0f) }
    LaunchedEffect(motionReduced) {
        if (motionReduced) enterProgress.snapTo(1f)
        else enterProgress.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 520f))
    }
    val border = if (reduceTransparency) {
        Modifier.border(0.75.dp, colors.outlineSubtle, RavenShapes.DialogShape)
    } else {
        Modifier.border(
            width = 0.55.dp,
            brush = Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.36f),
                0.42f to Color.White.copy(alpha = 0.06f),
                1f to Color.White.copy(alpha = 0.16f),
            ),
            shape = RavenShapes.DialogShape,
        )
    }

    RavenPanelDialog(onDismissRequest, dismissOnScrimClick, dismissOnBackPress, secure = secure) { focusModifier ->
        Surface(
            modifier = modifier
                .width(dialogWidth)
                .heightIn(max = maxHeight)
                .imePadding()
                .graphicsLayer {
                    val p = if (motionReduced) 1f else enterProgress.value
                    val s = 0.94f + 0.06f * p
                    scaleX = s
                    scaleY = s
                    alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
                }
                .ravenElevation(RavenElevationLevel.Modal, cornerRadius = RavenShapes.DialogRadius)
                .then(focusModifier)
                .then(border)
                .testTag("raven_dialog"),
            shape = RavenShapes.DialogShape,
            color = Color.Transparent,
            contentColor = colors.inkPrimary,
            tonalElevation = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .ravenFrostedBackdropLayer(
                        shape = RavenShapes.DialogShape,
                        tier = RavenMaterialTier.ULTRA_THICK,
                    ),
            ) {
                RavenPanelRim()
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun RavenPanelDialog(
    onDismissRequest: () -> Unit,
    dismissOnScrimClick: Boolean,
    dismissOnBackPress: Boolean,
    secure: Boolean = false,
    content: @Composable (Modifier) -> Unit,
) {
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = dismissOnScrimClick,
            dismissOnBackPress = dismissOnBackPress,
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        RavenSecureWindowEffect(secure = secure)
        val focusRequester = remember { FocusRequester() }
        val feedback = LocalRavenFeedback.current
        LaunchedEffect(Unit) {
            feedback.perform(RavenFeedbackEffect.SHEET_OPEN)
            runCatching { focusRequester.requestFocus() }
        }

        // Keep the platform window and its scrim on one transition, including on dismissal.
        val view = LocalView.current
        val window = remember(view) { findDialogWindow(view) }
        val defaultAnimations = remember(window) { window?.attributes?.windowAnimations ?: 0 }
        val animations = if (LocalMotionReduced.current) 0 else defaultAnimations
        SideEffect {
            if (window != null && window.attributes.windowAnimations != animations) {
                window.setWindowAnimations(animations)
            }
        }

        RavenWindowBlurEffect(config = RavenWindowBlurConfig.Dialog)
        content(Modifier.ravenPanelFocus(focusRequester, dismissOnBackPress, onDismissRequest))
    }
}

internal fun Modifier.ravenPanelFocus(
    focusRequester: FocusRequester,
    dismissOnBackPress: Boolean,
    onDismissRequest: () -> Unit,
): Modifier = focusRequester(focusRequester)
    .focusable()
    .onPreviewKeyEvent { keyEvent ->
        if (dismissOnBackPress && keyEvent.type == KeyEventType.KeyUp && keyEvent.key == Key.Escape) {
            onDismissRequest()
            true
        } else {
            false
        }
    }

@Composable
internal fun RavenPanelRim() {
    if (LocalReduceTransparency.current) return
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier.fillMaxWidth().height(1.dp).background(
            Brush.horizontalGradient(listOf(Color.Transparent, colors.lightRimTop, Color.Transparent)),
        ),
    )
}
