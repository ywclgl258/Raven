package com.raven.app.feature.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.raven.app.core.designsystem.component.RavenCompactActionPill
import com.raven.app.core.designsystem.component.RavenCompactPillTone

@Composable
internal fun PlayerMiniControlPill(
    text: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    actionLabel: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    RavenCompactActionPill(
        text = text,
        onClick = onClick,
        modifier = modifier.semantics { contentDescription = "$actionLabel，$text" },
        tone = if (highlighted) RavenCompactPillTone.HighContrast else RavenCompactPillTone.Overlay,
        enabled = enabled,
    )
}
