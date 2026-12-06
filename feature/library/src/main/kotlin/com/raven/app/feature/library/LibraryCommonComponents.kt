package com.raven.app.feature.library

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenCompactBanner
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.SiteId

/**
 * MediaKind filter option supporting `全部 / 视频 / 漫画 / 连载漫画 / 写真 / 音声`.
 */
enum class LibraryMediaFilter(val label: String, val mediaKind: MediaKind?) {
    ALL("全部", null),
    VIDEO("视频", MediaKind.VIDEO),
    COMIC("漫画", MediaKind.COMIC),
    SERIAL_COMIC("连载漫画", MediaKind.SERIAL_COMIC),
    PHOTO("写真", MediaKind.PHOTO),
    AUDIO("音声", MediaKind.AUDIO),
    NOVEL("轻小说", MediaKind.NOVEL);

    companion object {
        fun fromKind(kind: MediaKind?): LibraryMediaFilter = when (kind) {
            null -> ALL
            MediaKind.VIDEO -> VIDEO
            MediaKind.COMIC -> COMIC
            MediaKind.SERIAL_COMIC -> SERIAL_COMIC
            MediaKind.PHOTO -> PHOTO
            MediaKind.AUDIO -> AUDIO
            MediaKind.NOVEL -> NOVEL
        }
    }
}

@Composable
internal fun LibraryMediaFilterChips(
    selected: LibraryMediaFilter,
    onSelect: (LibraryMediaFilter) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
) {
    RavenFilterChipRow(
        items = LibraryMediaFilter.entries,
        selectedItem = selected,
        labelProvider = { it.label },
        onItemSelected = onSelect,
        keyProvider = { it.name },
        contentPadding = contentPadding,
        modifier = modifier,
    )
}

@Composable
internal fun LibrarySiteFilterChips(
    options: List<SiteFilterOption>,
    selectedSiteId: SiteId?,
    onSelectSite: (SiteId?) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
) {
    if (options.isEmpty()) return
    val allEntries: List<SiteFilterOption?> = remember(options) { listOf(null) + options }
    val selectedOption = remember(options, selectedSiteId) {
        if (selectedSiteId == null) null else options.firstOrNull { it.siteId == selectedSiteId }
    }
    RavenFilterChipRow(
        items = allEntries,
        selectedItem = selectedOption,
        labelProvider = { it?.label ?: "全部站点" },
        onItemSelected = { onSelectSite(it?.siteId) },
        keyProvider = { it?.siteId?.value ?: "_all_sites" },
        contentPadding = contentPadding,
        modifier = modifier,
    )
}

/**
 * Compact Obsidian banner used for transient action results, import status, or network alerts.
 */
@Composable
internal fun LibraryFeedbackBanner(
    message: String,
    modifier: Modifier = Modifier,
    tone: RavenStatusTone = RavenStatusTone.NEUTRAL,
    onDismiss: (() -> Unit)? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
) {
    RavenCompactBanner(
        message = message,
        tone = tone,
        icon = RavenIcons.Filled.Info,
        messageMaxLines = 3,
        modifier = modifier,
        trailing = {
            if (!actionLabel.isNullOrBlank() && onActionClick != null) {
                RavenTextButton(
                    text = actionLabel,
                    onClick = onActionClick,
                )
            }
            if (onDismiss != null) {
                RavenIconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp),
                    contentDescription = "关闭提示",
                ) {
                    Icon(
                        imageVector = RavenIcons.Outlined.Close,
                        contentDescription = null,
                        tint = LocalRavenColors.current.inkSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        },
    )
}
