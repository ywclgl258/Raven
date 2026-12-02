package com.raven.app.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.raven.app.core.designsystem.component.RavenInlineBanner
import com.raven.app.core.designsystem.component.RavenStatusTone

/**
 * Obsidian semantic callout banner (info / success / warning / error) for non-blocking status
 * feedback, security reminders, and deferred cold-start notices. Delegates to the shared
 * [RavenInlineBanner] so all features render one callout structure.
 */
@Composable
internal fun SettingsNoticeBanner(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    icon: ImageVector? = null,
    announceChanges: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    RavenInlineBanner(
        message = message,
        modifier = modifier,
        title = title,
        tone = tone,
        icon = icon,
        announceChanges = announceChanges,
        action = action,
    )
}
