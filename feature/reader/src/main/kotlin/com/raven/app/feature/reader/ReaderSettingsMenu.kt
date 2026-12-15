package com.raven.app.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBackAction
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenBottomSheetStyle
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.designsystem.theme.rememberRavenWindowSize
import com.raven.app.core.model.ReaderSection

internal class ReaderSettingsPage(
    val id: ReaderSection,
    val title: String,
    val summary: String,
    val icon: ImageVector,
    val content: @Composable () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSettingsMenu(
    pages: List<ReaderSettingsPage>,
    onDismiss: () -> Unit,
    work: ReaderWork,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
) {
    val discussion = work.loadComments?.let { load ->
        ReaderSettingsPage(ReaderSection.COMMENTS, "作品评论", "查看读者讨论", RavenIcons.Outlined.Groups) {
            WorkCommentList(load)
        }
    }
    val byId = (listOfNotNull(discussion) + pages).associateBy { it.id }
    val visible = work.layout.settings(byId.keys.toList()).mapNotNull(byId::get)
    var selected by rememberSaveable { mutableStateOf<ReaderSection?>(null) }
    val page = visible.firstOrNull { it.id == selected }
    val menuScroll = rememberScrollState()
    val back = { selected = null }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        style = RavenBottomSheetStyle(opaque = true, dismissOnBackPress = page == null),
    ) {
        BackHandler(enabled = page != null, onBack = back)
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = rememberRavenWindowSize().heightDp.dp * 0.84f),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            ReaderSettingsHeader(page?.title, subtitle, back, onDismiss)
            if (page == null) {
                Column(Modifier.verticalScroll(menuScroll), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                    val separate = discussion != null && visible.firstOrNull() === discussion
                    if (separate) ReaderMenuGroup(visible.take(1)) { selected = it }
                    ReaderMenuGroup(if (separate) visible.drop(1) else visible) { selected = it }
                }
            } else if (page === discussion) {
                page.content()
            } else key(page.id) {
                Column(Modifier.verticalScroll(rememberScrollState())) { page.content() }
            }
        }
    }
}

@Composable
private fun ReaderSettingsHeader(
    pageTitle: String?,
    subtitle: String?,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalRavenColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (pageTitle != null) RavenBackAction(onBack, contentDescription = "返回阅读设置")
        Column(Modifier.weight(1f)) {
            Text(
                text = pageTitle ?: "阅读设置",
                style = MaterialTheme.typography.titleLarge,
                color = colors.inkPrimary,
                modifier = Modifier.semantics { heading() },
            )
            if (pageTitle == null && !subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.inkSecondary)
            }
        }
        RavenIconButton(onClick = onDismiss, contentDescription = "关闭阅读设置") {
            Icon(RavenIcons.Outlined.Close, contentDescription = null, tint = colors.inkPrimary)
        }
    }
}

@Composable
private fun ReaderMenuGroup(pages: List<ReaderSettingsPage>, onSelect: (ReaderSection) -> Unit) {
    RavenGroupedSection {
        pages.forEachIndexed { index, page ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = page.title,
                subtitle = page.summary,
                icon = page.icon,
                showChevron = true,
                onClick = { onSelect(page.id) },
            )
        }
    }
}
