package com.raven.app.feature.settings.auth

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.theme.LocalRavenColors

/**
 * Draws the floating challenge content as a rounded card on the app's canvas so the window reads
 * as an overlay rather than a screen takeover. Shared by the verification and gallery-unlock
 * windows so both look identical.
 */
@Composable
internal fun ChallengeWindowFrame(content: @Composable () -> Unit) {
    val colors = LocalRavenColors.current
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RoundedCornerShape(28.dp),
        color = colors.canvas,
        content = content,
    )
}
