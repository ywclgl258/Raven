package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBloubPresence
import com.raven.app.core.designsystem.component.RAVEN_SLOW_LOAD_MS
import com.raven.app.core.designsystem.component.rememberRavenSkeletonVisible
import com.raven.app.core.designsystem.component.RavenAnimatedLabel
import com.raven.app.core.designsystem.component.RavenLoadingAction
import com.raven.app.core.designsystem.component.RavenShimmerText
import com.raven.app.core.designsystem.motion.BloubMood
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun SearchActiveLoadingState(
    subtitle: String,
    onChangeSite: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = LocalRavenColors.current
    val waiting = onChangeSite != null && rememberRavenSkeletonVisible(RAVEN_SLOW_LOAD_MS)
    Column(
        modifier = Modifier.fillMaxSize().testTag("search_loading"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        ) {
            RavenBloubPresence(
                mood = BloubMood.SEARCHING,
                size = 64.dp,
            )
            RavenAnimatedLabel(
                text = if (waiting) "站点响应较慢，仍在搜索…" else subtitle,
                modifier = Modifier.weight(1f, fill = false),
            ) { label ->
                RavenShimmerText(
                    text = label, style = MaterialTheme.typography.bodyMedium,
                    color = colors.inkSecondary, highlightColor = colors.inkPrimary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (onChangeSite != null) {
                RavenLoadingAction(waiting, "换站", onChangeSite, Modifier.testTag("search_slow_switch"))
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            content()
        }
    }
}
