package com.raven.app.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.tabular
import kotlinx.coroutines.delay

/**
 * Compact inline banner used to surface favorite/download outcomes from the long-press sheet.
 * Mirrors the Library feedback banner styling so messages read consistently across features.
 */
internal const val BROWSE_MESSAGE_TIMEOUT_MS: Long = 3_200L

@Composable
internal fun BrowseActionMessageBanner(
    message: String?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (message.isNullOrBlank()) return
    val colors = LocalRavenColors.current
    // 收藏/下载这类结果只是一次性确认：看完就收起，避免长期占住列表顶部。
    LaunchedEffect(message) {
        delay(BROWSE_MESSAGE_TIMEOUT_MS)
        onDismiss()
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("browse_action_message"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Info,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = RavenIcons.Outlined.Close,
                contentDescription = "关闭提示",
                tint = colors.inkTertiary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

@Composable
internal fun BrowseRefreshFeedback(
    errorMessage: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val host = remember { SnackbarHostState() }
    val retry by rememberUpdatedState(onRetry)
    LaunchedEffect(errorMessage) {
        if (errorMessage.isNullOrBlank()) return@LaunchedEffect
        val result = host.showSnackbar(
            message = "刷新失败，已保留当前内容。$errorMessage",
            actionLabel = "重试",
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) retry()
    }
    SnackbarHost(hostState = host, modifier = modifier)
}

/**
 * Compact pill indicating a restored scroll position anchor when available.
 */
@Composable
internal fun RestoredAnchorBanner(
    throughPage: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onJump: (() -> Unit)? = null,
) {
    val colors = LocalRavenColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.AutoAwesome,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = "上次浏览至第 $throughPage 页",
            style = MaterialTheme.typography.bodySmall.tabular(),
            color = colors.inkSecondary,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        if (onJump != null) {
            RavenTextButton(
                text = "定位",
                onClick = onJump,
                size = RavenButtonSize.Small,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        RavenTextButton(
            text = "隐藏",
            onClick = onDismiss,
            size = RavenButtonSize.Small,
            tone = RavenTextButtonTone.Subtle,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
