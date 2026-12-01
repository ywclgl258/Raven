package com.raven.app.feature.reader

import androidx.compose.foundation.layout.size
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
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.motion.MorphSpringPreset
import com.raven.app.core.designsystem.motion.RavenMorphIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors

@Composable
internal fun GalleryTagSources(
    state: TagActionState,
    onSearchTag: (crossSite: Boolean) -> Unit,
    onCopyTag: (text: String) -> Unit,
    onToggleSubscription: () -> Unit,
    copyText: String,
) {
    val colors = LocalRavenColors.current
    RavenGroupedRow(
        title = "本站搜索该标签",
        subtitle = "在当前搜索站点查找该标签作品",
        icon = RavenIcons.Outlined.Search,
        showChevron = true,
        onClick = { onSearchTag(false) },
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "跨站搜索该标签",
        subtitle = "在全部可搜索站点中查找该标签作品",
        icon = RavenIcons.Outlined.TravelExplore,
        showChevron = true,
        onClick = { onSearchTag(true) },
    )
    RavenGroupedDivider(insetWithIcon = true)
    RavenGroupedRow(
        title = "复制标签",
        subtitle = "复制可读标签名「$copyText」到剪贴板",
        icon = RavenIcons.Outlined.ContentCopy,
        enabled = copyText.isNotBlank(),
        onClick = { onCopyTag(copyText) },
    )
    RavenGroupedDivider(insetWithIcon = true)
    GalleryMorphGroupedRow(
        title = if (state.isSubscribed) "取消订阅标签更新" else "订阅标签更新",
        onClick = onToggleSubscription,
        leadingIcon = {
            RavenMorphToggleIcon(
                active = state.isSubscribed,
                activeGlyph = RavenMorphIcons.BellActive,
                inactiveGlyph = RavenMorphIcons.BellOutline,
                activeTint = colors.crimson,
                inactiveTint = colors.inkPrimary,
                size = 18.dp,
                springPreset = MorphSpringPreset.BOUNCY,
            )
        },
    )
    RavenGroupedDivider(insetWithIcon = true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TagActionBottomSheet(
    state: TagActionState,
    blockTagsGlobally: Boolean,
    onDismiss: () -> Unit,
    onSearchTag: (crossSite: Boolean) -> Unit,
    onCopyTag: (text: String) -> Unit,
    onToggleSubscription: () -> Unit,
    onToggleBlocked: () -> Unit,
    onSaveCustomTranslation: (String) -> Unit,
) {
    val colors = LocalRavenColors.current
    val isEditingTranslationState = remember(state.tag.slug, state.tag.namespace) { mutableStateOf(false) }
    var isEditingTranslation by isEditingTranslationState
    val editedChineseNameState = remember(state.tag.slug, state.tag.namespace, state.translatedLabel) {
        mutableStateOf(
            if (state.translatedLabel != state.tag.slug && state.translatedLabel != state.tag.label) {
                state.translatedLabel
            } else {
                ""
            },
        )
    }

    val subtitle = buildList {
        if (state.tag.namespace.isNotBlank()) add(state.tag.namespace)
        if (state.tag.slug != state.translatedLabel) add(state.tag.slug)
    }.joinToString(" · ").takeIf(String::isNotBlank)

    val copyText = tagClipboardText(state.translatedLabel, state.tag)
    RavenBottomSheet(
        onDismissRequest = onDismiss,
        title = state.translatedLabel,
        subtitle = subtitle,
        modifier = Modifier.testTag(ReaderTestTags.GALLERY_TAG_ACTION_SHEET),
    ) {
        RavenGroupedSection(title = "搜索标签") {
            GalleryTagSources(state, onSearchTag, onCopyTag, onToggleSubscription, copyText)
            RavenGroupedRow(
                title = "编辑中文译名",
                subtitle = if (state.translatedLabel != state.tag.slug) {
                    "当前译名：${state.translatedLabel}"
                } else {
                    "为该标签自定义中文译名并立即全局生效"
                },
                icon = RavenIcons.Outlined.Translate,
                iconTint = if (isEditingTranslation) colors.crimson else colors.inkPrimary,
                onClick = { isEditingTranslation = !isEditingTranslation },
                modifier = Modifier.testTag("gallery_tag_edit_translation_row"),
            )
            GalleryTagTranslationEditor(onSaveCustomTranslation, isEditingTranslationState, editedChineseNameState)
            RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = when {
                    state.isBlocked -> "取消屏蔽该标签"
                    blockTagsGlobally -> "全局屏蔽该标签"
                    else -> "在当前站点屏蔽该标签"
                },
                subtitle = when {
                    state.isBlocked -> "当前已被过滤隐藏，点击立即解除屏蔽"
                    blockTagsGlobally -> "屏蔽后将在全部站点同步生效并自动注入搜索排除"
                    else -> "仅影响当前站点，不污染其他来源"
                },
                icon = RavenIcons.Outlined.Block,
                destructive = !state.isBlocked,
                onClick = onToggleBlocked,
            )
        }
    }
}
