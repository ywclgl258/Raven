package com.raven.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenButtonRow
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenPrimaryButton
import com.raven.app.core.designsystem.component.RavenPrimaryButtonVariant
import com.raven.app.core.designsystem.component.RavenSecondaryButton
import com.raven.app.core.designsystem.component.RavenStatusPill
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
import com.raven.app.core.sitespi.ResolvedLink

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedLinkConfirmationSheet(
    prompt: SharedLinkPrompt,
    onDismissRequest: () -> Unit,
    onConfirmOpen: (ResolvedLink) -> Unit,
) {
    val colors = LocalRavenColors.current
    val resolved = prompt.resolved
    val plugin = prompt.plugin
    val preview = remember(prompt) { prompt.preview() }

    RavenBottomSheet(
        onDismissRequest = onDismissRequest,
        title = if (resolved != null) "打开分享链接" else "无法识别链接",
        subtitle = if (plugin != null && resolved != null) {
            "已匹配 ${plugin.descriptor.displayName} · ${preview.label}"
        } else {
            "暂不支持该链接所属的站点或路径格式"
        },
        trailingAction = if (plugin != null) {
            {
                RavenStatusPill(
                    text = plugin.descriptor.shortName,
                    tone = RavenStatusTone.ACCENT,
                )
            }
        } else {
            null
        },
        modifier = Modifier.testTag("shared_link_sheet"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (resolved != null && plugin != null) {
                RavenGroupedSection {
                    RavenGroupedRow(
                        title = plugin.descriptor.displayName,
                        subtitle = preview.label,
                        icon = preview.icon,
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RavenShapes.ControlShape)
                    .background(colors.surface1)
                    .border(0.5.dp, colors.hairline, RavenShapes.ControlShape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text(
                    text = preview.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.inkSecondary,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.height(2.dp))
            SharedLinkActions(resolved, onDismissRequest, onConfirmOpen)
        }
    }
}

private data class SharedLinkPreview(val label: String, val icon: ImageVector, val url: String)

private fun SharedLinkPrompt.preview(): SharedLinkPreview = when (val link = resolved) {
    is ResolvedLink.Audio -> SharedLinkPreview("音声作品", RavenIcons.Outlined.GraphicEq, link.canonicalUrl)
    is ResolvedLink.Video -> SharedLinkPreview("视频作品", RavenIcons.Outlined.Movie, link.canonicalUrl)
    is ResolvedLink.Gallery -> SharedLinkPreview(
        link.pageIndex?.let { "图集 · 第 $it 页" } ?: "漫画 / 图集",
        RavenIcons.Outlined.AutoStories, link.canonicalUrl,
    )
    is ResolvedLink.Directory -> SharedLinkPreview("站点目录", RavenIcons.Outlined.FolderOpen, link.canonicalUrl)
    is ResolvedLink.Novel -> SharedLinkPreview(
        if (link.chapterId != null) "轻小说 · 章节" else "轻小说作品",
        RavenIcons.Outlined.AutoStories,
        link.chapterUrl ?: link.canonicalUrl,
    )
    is ResolvedLink.Feed -> SharedLinkPreview("站点列表", RavenIcons.Outlined.Explore, rawText)
    null -> SharedLinkPreview("未识别链接", RavenIcons.Outlined.Link, rawText)
}

@Composable
private fun SharedLinkActions(resolved: ResolvedLink?, onDismissRequest: () -> Unit, onConfirmOpen: (ResolvedLink) -> Unit) {
    if (resolved != null) {
        RavenButtonRow(
            secondary = { btnModifier ->
                RavenSecondaryButton(
                    text = "取消",
                    onClick = onDismissRequest,
                    modifier = btnModifier.testTag("shared_link_cancel_button"),
                )
            },
            primary = { btnModifier ->
                RavenPrimaryButton(
                    text = "立即打开",
                    onClick = { onConfirmOpen(resolved) },
                    variant = RavenPrimaryButtonVariant.Cta,
                    modifier = btnModifier.testTag("shared_link_confirm_button"),
                )
            },
        )
    } else {
        RavenButtonRow(
            primary = { btnModifier ->
                RavenSecondaryButton(
                    text = "知道了",
                    onClick = onDismissRequest,
                    modifier = btnModifier.testTag("shared_link_cancel_button"),
                )
            },
        )
    }
}
