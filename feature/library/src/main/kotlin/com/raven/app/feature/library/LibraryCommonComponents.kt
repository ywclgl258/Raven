package com.raven.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenButtonSize
import com.raven.app.core.designsystem.component.RavenFilterChipRow
import com.raven.app.core.designsystem.component.RavenStatusTone
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenShapes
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
    AUDIO("音声", MediaKind.AUDIO);

    companion object {
        fun fromKind(kind: MediaKind?): LibraryMediaFilter = when (kind) {
            null -> ALL
            MediaKind.VIDEO -> VIDEO
            MediaKind.COMIC -> COMIC
            MediaKind.SERIAL_COMIC -> SERIAL_COMIC
            MediaKind.PHOTO -> PHOTO
            MediaKind.AUDIO -> AUDIO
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
    val colors = LocalRavenColors.current
    val accent = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.inkSecondary
        RavenStatusTone.ACCENT -> colors.crimson
        RavenStatusTone.SUCCESS -> colors.success
        RavenStatusTone.WARNING -> colors.warning
        RavenStatusTone.ERROR -> colors.error
    }
    val container = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.surface2
        else -> accent.copy(alpha = 0.14f)
    }
    val borderColor = when (tone) {
        RavenStatusTone.NEUTRAL -> colors.hairline
        else -> accent.copy(alpha = 0.30f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RavenShapes.ControlShape)
            .background(container)
            .border(0.5.dp, borderColor, RavenShapes.ControlShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = RavenIcons.Filled.Info,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.inkPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!actionLabel.isNullOrBlank() && onActionClick != null) {
            RavenTextButton(
                text = actionLabel,
                onClick = onActionClick,
                size = RavenButtonSize.Small,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                )
            }
        }
        if (onDismiss != null) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    imageVector = RavenIcons.Outlined.Close,
                    contentDescription = "关闭提示",
                    tint = colors.inkSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
