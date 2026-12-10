package com.raven.app.feature.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.component.RavenTextButtonTone
import com.raven.app.core.model.MediaItem

/**
 * Negative-feedback sheet for a recommendation card.
 *
 * The user can skip the work for a while or block it outright. Blocking never expires, so the
 * sheet always offers a way to take a block back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExploreRecommendationFeedbackSheet(
    item: MediaItem,
    blockedCount: Int,
    onSkip: () -> Unit,
    onBlock: () -> Unit,
    onRestoreBlocked: () -> Unit,
    onDismiss: () -> Unit,
) {
    RavenBottomSheet(
        title = "不想看这个？",
        subtitle = item.title,
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            RavenTextButton(
                text = "划走这个作品",
                onClick = onSkip,
                tone = RavenTextButtonTone.Neutral,
                modifier = Modifier.testTag("explore_rec_skip"),
            )
            RavenTextButton(
                text = "屏蔽，不再推荐",
                onClick = onBlock,
                tone = RavenTextButtonTone.Error,
                modifier = Modifier.testTag("explore_rec_block"),
            )
            if (blockedCount > 0) {
                RavenTextButton(
                    text = "恢复已屏蔽的 $blockedCount 个作品",
                    onClick = onRestoreBlocked,
                    modifier = Modifier.testTag("explore_rec_restore"),
                )
            }
            Text(
                "这些记录只保存在本设备。",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}