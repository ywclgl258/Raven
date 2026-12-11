@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.raven.app.feature.library

import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.model.UpdateInboxItem

@Composable
internal fun InboxItemMenu(
    navigator: LibraryNavigator,
    uiState: SubscriptionsUiState,
    actions: SubscriptionsScreenActions,
    onDismiss: () -> Unit,
    target: UpdateInboxItem,
) {
    val siteLabel = uiState.siteLabels[target.item.siteId] ?: target.item.siteId.value
    val sourcePrefix = target.sourceKind.displayLabel()
    RavenBottomSheet(
        onDismissRequest = { onDismiss() },
        title = "更新操作",
        subtitle = "$siteLabel · $sourcePrefix：${target.sourceLabel}",
    ) {
        RavenGroupedRow(
            title = "打开作品",
            subtitle = target.item.title,
            icon = RavenIcons.Outlined.PlayArrow,
            showChevron = true,
            onClick = {
                if (!target.isRead) actions.inbox.markRead(target.id)
                onDismiss()
                navigator.openInboxItem(target)
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
        LibraryMorphGroupedRow(
            title = if (target.isRead) "标为未读" else "标为已读",
            glyph = if (target.isRead) RavenMorphIcons.MailUnread else RavenMorphIcons.MailRead,
            onClick = {
                if (target.isRead) actions.inbox.markUnread(target.id) else actions.inbox.markRead(target.id)
                onDismiss()
            },
        )
        RavenGroupedDivider(insetWithIcon = true)
        RavenGroupedRow(
            title = "删除这条更新",
            icon = RavenIcons.Outlined.DeleteOutline,
            destructive = true,
            onClick = {
                actions.inbox.deleteInboxItem(target)
                onDismiss()
            },
        )
    }
}
