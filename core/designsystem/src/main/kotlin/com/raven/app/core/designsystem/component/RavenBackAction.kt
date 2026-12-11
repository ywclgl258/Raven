package com.raven.app.core.designsystem.component

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

/**
 * Unified top-bar back affordance: shared chevron, ink-primary tint and accessibility label so
 * every screen stops re-assembling the same icon button by hand.
 */
@Composable
fun RavenBackAction(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "返回",
) {
    val colors = LocalRavenColors.current
    RavenIconButton(
        onClick = onClick,
        modifier = modifier,
        contentDescription = contentDescription,
    ) {
        Icon(
            imageVector = RavenIcons.AutoMirrored.ArrowBack,
            contentDescription = null,
            tint = colors.inkPrimary,
        )
    }
}
