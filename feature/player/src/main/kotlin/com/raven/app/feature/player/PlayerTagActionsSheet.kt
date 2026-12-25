package com.raven.app.feature.player

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenBottomSheet
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenMorphToggleIcon
import com.raven.app.core.designsystem.component.RavenSheetContentColumn
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.AuthorRef

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTagActionsSheet(
    tag: PlayerTagDisplay,
    onDismiss: () -> Unit,
    onOpenTagFeed: () -> Unit,
    onToggleFavorite: () -> Unit,
    onSaveCustomTranslation: (String) -> Unit,
    onCopyTag: (String) -> Unit = {},
    onCrossSiteSearch: () -> Unit = {},
) {
    val colors = LocalRavenColors.current
    val isEditingTranslationState = remember(tag.tag.slug, tag.tag.namespace) { mutableStateOf(false) }
    var isEditingTranslation by isEditingTranslationState
    val editedChineseNameState = remember(tag.tag.slug, tag.tag.namespace, tag.translatedLabel) {
        mutableStateOf(tag.translatedLabel.orEmpty())
    }
    val copyText = tag.displayLabel.trim().ifBlank { tag.tag.label.trim() }.ifBlank { tag.tag.slug.trim() }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = tag.displayLabel,
        subtitle = tag.tag.slug.takeIf { it != tag.displayLabel && it.isNotBlank() },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_TAG_SHEET),
    ) {
        RavenSheetContentColumn {
            RavenGroupedSection {
                RavenGroupedRow(
                    title = "查看该标签下的作品",
                    icon = RavenIcons.Outlined.Tag,
                    showChevron = true,
                    onClick = onOpenTagFeed,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "跨站搜索该标签",
                    subtitle = "在全部可搜索站点中查找该标签作品",
                    icon = RavenIcons.Outlined.TravelExplore,
                    showChevron = true,
                    onClick = onCrossSiteSearch,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "复制标签",
                    subtitle = "复制「$copyText」到剪贴板",
                    icon = RavenIcons.Outlined.ContentCopy,
                    enabled = copyText.isNotBlank(),
                    onClick = { onCopyTag(copyText) },
                )
                RavenGroupedDivider(insetWithIcon = true)
                PlayerTagSubscriptionRow(tag, onToggleFavorite)
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "编辑中文译名",
                    subtitle = tag.translatedLabel?.let { "当前译名：$it" } ?: "为该标签自定义中文译名并立即全局生效",
                    icon = RavenIcons.Outlined.Translate,
                    iconTint = if (isEditingTranslation) colors.crimson else colors.inkPrimary,
                    onClick = { isEditingTranslation = !isEditingTranslation },
                    modifier = Modifier.testTag("player_tag_edit_translation_row"),
                )
                PlayerTagTranslationEditor(onSaveCustomTranslation, isEditingTranslationState, editedChineseNameState)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerAuthorActionsSheet(
    author: AuthorRef,
    onDismiss: () -> Unit,
    onCopyAuthorName: (String) -> Unit,
    onOpenAuthorFeed: () -> Unit,
    onCrossSiteSearch: () -> Unit,
) {
    val displayName = author.name.trim().ifBlank { author.id.trim() }
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = displayName.ifBlank { "作者" },
        subtitle = author.role.takeIf { it.isNotBlank() } ?: "作者操作",
        modifier = Modifier.testTag("player_author_action_sheet"),
    ) {
        RavenSheetContentColumn {
            RavenGroupedSection {
                RavenGroupedRow(
                    title = "复制作者名",
                    subtitle = "复制「$displayName」到剪贴板",
                    icon = RavenIcons.Outlined.ContentCopy,
                    enabled = displayName.isNotBlank(),
                    onClick = { onCopyAuthorName(displayName) },
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "本站查看该作者作品",
                    subtitle = "在当前站点筛选该作者作品",
                    icon = RavenIcons.Outlined.Search,
                    showChevron = true,
                    onClick = onOpenAuthorFeed,
                )
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = "跨站搜索作者",
                    subtitle = "在全部可搜索站点中查找该作者作品",
                    icon = RavenIcons.Outlined.TravelExplore,
                    showChevron = true,
                    onClick = onCrossSiteSearch,
                )
            }
        }
    }
}

@Composable
private fun PlayerTagSubscriptionRow(tag: PlayerTagDisplay, onToggleFavorite: () -> Unit) {
    val colors = LocalRavenColors.current
    PlayerMorphGroupedRow(
        title = if (tag.isSubscribed) "取消订阅标签更新" else "订阅标签更新",
        iconBadgeModifier = Modifier.ravenBurstFeedback(
            trigger = tag.isSubscribed,
            burstColor = colors.crimson,
        ),
        leadingIcon = {
            RavenMorphToggleIcon(
                active = tag.isSubscribed,
                activeGlyph = RavenMorphIcons.BellActive,
                inactiveGlyph = RavenMorphIcons.BellOutline,
                activeTint = colors.crimson,
                inactiveTint = colors.inkPrimary,
                size = 18.dp,
                springPreset = MorphSpringPreset.BOUNCY,
            )
        },
        onClick = onToggleFavorite,
    )
}
