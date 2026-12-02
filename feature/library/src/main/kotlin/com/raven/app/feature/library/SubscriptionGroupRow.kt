@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCircularProgress
import com.raven.app.core.designsystem.component.RavenDropdownMenu
import com.raven.app.core.designsystem.component.RavenDropdownMenuItem
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.designsystem.theme.ravenSpringPress
import com.raven.app.core.model.SearchScope
import com.raven.app.core.model.SiteId
import com.raven.app.core.designsystem.theme.RavenExtendedColors

@Composable
internal fun GroupActions(
    colors: RavenExtendedColors,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    group: SubscriptionGroup,
    isChecking: Boolean,
    onCheck: () -> Unit,
) {
    var menuExpanded by remember(group.key) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        RavenIconButton(
            onClick = onCheck,
            enabled = !isChecking,
            modifier = Modifier.size(48.dp),
            contentDescription = if (isChecking) null else "检查整组更新",
        ) {
            if (isChecking) {
                RavenCircularProgress(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.crimson,
                )
            } else {
                Icon(
                    imageVector = RavenIcons.Outlined.Refresh,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Box {
            RavenIconButton(
                onClick = { menuExpanded = true },
                modifier = Modifier.size(48.dp),
                contentDescription = "订阅更多操作",
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.MoreVert,
                    contentDescription = null,
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            RavenDropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                RavenDropdownMenuItem(
                    text = "修改订阅",
                    leadingIcon = RavenIcons.Outlined.Edit,
                    onClick = {
                        menuExpanded = false
                        onEdit()
                    },
                )
                RavenDropdownMenuItem(
                    text = "删除订阅",
                    leadingIcon = RavenIcons.Outlined.DeleteOutline,
                    destructive = true,
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubscriptionGroupRow(
    group: SubscriptionGroup,
    siteLabels: Map<SiteId, String>,
    isChecking: Boolean,
    onCheck: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalRavenColors.current
    val siteNames = group.subscriptions
        .map { siteLabels[it.siteId] ?: it.siteId.value }
        .joinToString(" · ")


    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.CardShape)
            .background(colors.surface1)
            .border(0.5.dp, colors.hairline, RavenShapes.CardShape)
            .ravenSpringPress()
            .clickable(role = Role.Button, onClick = onEdit)
            .padding(12.dp)
            .testTag("subscription_group_${group.key}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubscriptionGroupIcon()

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = group.label,
                style = MaterialTheme.typography.titleSmall,
                color = colors.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                RavenStatusPill(text = group.coverage.label, tone = RavenStatusTone.ACCENT)
                RavenStatusPill(text = "${group.siteCount} 站点")
                RavenStatusPill(
                    text = "${group.unreadCount} 未读",
                    tone = if (group.unreadCount > 0) RavenStatusTone.ACCENT else RavenStatusTone.NEUTRAL,
                )
                if (group.scope != SearchScope.TAG) {
                    RavenStatusPill(text = group.scope.displayLabel())
                }
            }
            if (siteNames.isNotBlank()) {
                Text(
                    text = siteNames,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        GroupActions(colors, onEdit, onDelete, group, isChecking, onCheck)
    }
}

@Composable
private fun SubscriptionGroupIcon() {
    val colors = LocalRavenColors.current
    Box(
        modifier = Modifier
            .size(38.dp)
            .clip(RavenShapes.ControlShape)
            .background(colors.surface2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = RavenIcons.Outlined.Tag,
            contentDescription = null,
            tint = colors.crimson,
            modifier = Modifier.size(18.dp),
        )
    }
}
