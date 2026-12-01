package com.raven.app.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import com.raven.app.core.designsystem.component.ravenBurstFeedback
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerTagActionsSheet(
    tag: PlayerTagDisplay,
    blockTagsGlobally: Boolean,
    onDismiss: () -> Unit,
    onOpenTagFeed: () -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleBlocked: () -> Unit,
    onSaveCustomTranslation: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    val isEditingTranslationState = remember(tag.tag.slug, tag.tag.namespace) { mutableStateOf(false) }
    var isEditingTranslation by isEditingTranslationState
    val editedChineseNameState = remember(tag.tag.slug, tag.tag.namespace, tag.translatedLabel) {
        mutableStateOf(tag.translatedLabel.orEmpty())
    }

    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = tag.displayLabel,
        subtitle = tag.tag.slug.takeIf { it != tag.displayLabel && it.isNotBlank() },
        modifier = Modifier.testTag(PlayerTestTags.PLAYER_TAG_SHEET),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RavenGroupedSection {
                RavenGroupedRow(
                    title = "查看该标签下的作品",
                    icon = RavenIcons.Outlined.Tag,
                    showChevron = true,
                    onClick = onOpenTagFeed,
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
                RavenGroupedDivider(insetWithIcon = true)
                RavenGroupedRow(
                    title = when {
                        tag.isBlocked -> "取消屏蔽该标签"
                        blockTagsGlobally -> "全局屏蔽该标签"
                        else -> "在当前站点屏蔽该标签"
                    },
                    subtitle = when {
                        tag.isBlocked -> "当前已被过滤隐藏，点击立即解除屏蔽"
                        blockTagsGlobally -> "屏蔽后将在全部站点自动过滤相关作品与搜索结果"
                        else -> "屏蔽后将过滤当前站点包含该标签的推荐和列表项"
                    },
                    icon = RavenIcons.Outlined.Block,
                    destructive = !tag.isBlocked,
                    onClick = onToggleBlocked,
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
