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
    val onClick: (() -> Unit)? = null,
    val enabled: Boolean = true,
    val active: Boolean = false,
    val livePreview: Boolean = false,
    val content: @Composable () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderSettingsMenu(
    menu: ReaderMenu,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    initial: ReaderSection? = null,
) {
    var selected by rememberSaveable(initial) { mutableStateOf(initial) }
    val page = menu.items[selected]?.takeIf { it.onClick == null }
    val menuScroll = rememberScrollState()
    val back = { selected = null }
    fun select(item: ReaderSettingsPage) {
        val action = item.onClick
        if (action == null) selected = item.id else {
            onDismiss()
            action()
        }
    }
    val isLivePreview = page?.livePreview == true
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        style = RavenBottomSheetStyle(
            opaque = true,
            dismissOnBackPress = page == null,
            scrimAlpha = if (isLivePreview) 0.12f else null,
        ),
    ) {
        BackHandler(enabled = page != null, onBack = if (selected == initial) onDismiss else back)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = rememberRavenWindowSize().heightDp.dp * if (isLivePreview) 0.46f else 0.84f),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item),
        ) {
            ReaderSettingsHeader(page?.title, subtitle, back, onDismiss)
            if (page == null) {
                Column(Modifier.verticalScroll(menuScroll), verticalArrangement = Arrangement.spacedBy(RavenSpacing.Item)) {
                    menu.groups.forEach { entries -> ReaderMenuGroup(entries, ::select) }
                }
            } else if (page.id == ReaderSection.THUMBNAILS) {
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
private fun ReaderMenuGroup(pages: List<ReaderSettingsPage>, onSelect: (ReaderSettingsPage) -> Unit) {
    RavenGroupedSection {
        pages.forEachIndexed { index, page ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = page.title,
                subtitle = page.summary.takeIf { it.isNotEmpty() },
                enabled = page.enabled,
                icon = page.icon,
                showChevron = page.onClick == null,
                onClick = { onSelect(page) },
            )
        }
    }
}
