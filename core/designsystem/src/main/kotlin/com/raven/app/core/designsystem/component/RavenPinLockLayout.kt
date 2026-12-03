package com.raven.app.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.ravenMotionFrameRate
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun PinLockLayout(modifier: Modifier, showError: Boolean, content: @Composable () -> Unit) {
    val colors = LocalRavenColors.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvas)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .testTag("raven_app_lock_overlay"),
        contentAlignment = Alignment.Center,
    ) {
        RavenAmbientBackdrop(
            modifier = Modifier.matchParentSize(),
            style = RavenAmbientBackdropStyle(
                starDensity = 0.85f,
                glowCenter = Offset(0.5f, 0.24f),
                glowAlpha = 0.13f,
                seed = 19L,
            ),
            glowColor = if (showError) colors.error else colors.crimson,
        )
        Column(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            content()
        }
    }
}

@Composable
internal fun PinLockHeading(displayError: String?, subtitle: String, shakeOffsetPx: Animatable<Float, AnimationVector1D>) {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .size(56.dp)
            .ravenMotionFrameRate(active = shakeOffsetPx.isRunning, withLayer = false)
            .graphicsLayer { translationX = shakeOffsetPx.value }
            .clip(CircleShape)
            .background(colors.surface2)
            .border(
                width = 0.5.dp,
                color = if (displayError != null) colors.error.copy(alpha = 0.65f) else colors.rimHighlight,
                shape = CircleShape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = RavenIcons.Filled.Lock,
            contentDescription = null,
            tint = if (displayError != null) colors.error else colors.crimson,
            modifier = Modifier.size(26.dp),
        )
    }

    Text(
        text = "应用已锁定",
        style = MaterialTheme.typography.headlineSmall,
        color = colors.inkPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics { heading() },
    )

    Text(
        text = displayError ?: subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = if (displayError != null) colors.error else colors.inkSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.semantics {
            if (displayError != null) {
                liveRegion = LiveRegionMode.Assertive
            }
        },
    )
}
