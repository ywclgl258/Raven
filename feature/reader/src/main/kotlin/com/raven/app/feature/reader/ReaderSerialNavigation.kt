package com.raven.app.feature.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.RavenTextButton
import com.raven.app.core.model.ReaderSection
import com.raven.app.core.model.ReaderSideRow
import com.raven.app.core.model.WorkLayout

/** Resolve only host-provided entries. Each action has a single home, with overflow in Settings. */
internal class ReaderMenu(
    layout: WorkLayout,
    pages: List<ReaderSettingsPage>,
    tools: List<ReaderSettingsPage>,
    val novel: Boolean = false,
) {
    private val config = layout.menu
    val items = (pages + tools).associateBy { it.id }
    val left = items[config.left]
    val right = items[config.right]
    val sidesOnToolbar = config.sideRow == ReaderSideRow.TOOLBAR ||
        (config.sideRow == ReaderSideRow.DEFAULT && novel)
    val progressBelow = config.progressBelow
    val toolbar: List<ReaderSettingsPage>
    val groups: List<List<ReaderSettingsPage>>

    init {
        val settings = ReaderSection.SETTINGS
        val sides = listOfNotNull(left?.id, right?.id)
        val steps = listOf(ReaderSection.PREVIOUS, ReaderSection.NEXT)
        val slots = if (sidesOnToolbar && sides.isNotEmpty()) 4 else 5
        val (navigation, choices) = pages.map { it.id }.partition {
            it == ReaderSection.THUMBNAILS || it == ReaderSection.BOOKMARKS
        }
        val defaults = tools.map { it.id } - steps - sides
        val shortcuts = if (!novel && config.more == null) {
            (navigation - sides).take((slots - defaults.size).coerceAtLeast(0))
        } else emptyList()
        val requested = (config.toolbar ?: (shortcuts + defaults)).filter { it in items && it !in sides }
        val first = requested.take(slots)
        val visible = if (settings in items && settings !in sides && settings !in first) {
            first.take(slots - 1) + settings
        } else first
        toolbar = visible.mapNotNull(items::get)
        val occupied = visible + sides + settings
        val overflow = requested - occupied
        val standard = navigation + layout.settings(choices)
        val additional = (config.more ?: standard).filter { it in items && it !in occupied }
        val order = (overflow + additional).distinct().ifEmpty {
            (standard - occupied).ifEmpty { standard }
        }
        val split = config.more == null && overflow.isEmpty()
        val sections = if (split) listOf(order.filter { it in navigation }, order - navigation) else listOf(order)
        groups = sections.map { group -> group.mapNotNull(items::get) }.filter { it.isNotEmpty() }
    }
}

@Composable
internal fun ReaderControlRows(
    menu: ReaderMenu,
    onPage: (ReaderSection) -> Unit,
    progress: @Composable () -> Unit,
) {
    fun activate(item: ReaderSettingsPage) {
        item.onClick?.invoke() ?: onPage(item.id)
    }
    listOf(menu.progressBelow, !menu.progressBelow).forEach { toolbar ->
        val withSides = menu.sidesOnToolbar == toolbar
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (withSides) menu.left?.let { ReaderSideButton(it, menu.novel) { activate(it) } }
            if (toolbar) ReaderTools(menu, ::activate) else Box(Modifier.weight(1f)) { progress() }
            if (withSides) menu.right?.let { ReaderSideButton(it, menu.novel) { activate(it) } }
        }
    }
}

@Composable
private fun RowScope.ReaderTools(menu: ReaderMenu, activate: (ReaderSettingsPage) -> Unit) {
    menu.toolbar.forEach { item ->
        val modifier = Modifier.weight(1f).readerToolTag(item.id)
        key(item.id) {
            if (menu.novel) ReaderTextTool(item, modifier) { activate(item) }
            else ReaderQuickBarButton(item.icon, item.title, item.active, { activate(item) }, modifier, item.enabled)
        }
    }
}

private val toolTags = mapOf(
    ReaderSection.THUMBNAILS to "reader_open_thumbnails",
    ReaderSection.BOOKMARKS to "reader_open_bookmarks",
    ReaderSection.CATALOG to ReaderTestTags.READER_CHAPTER_PICKER,
    ReaderSection.PREVIOUS to "reader_previous_chapter",
    ReaderSection.NEXT to "reader_next_chapter",
)

private fun Modifier.readerToolTag(id: ReaderSection) = toolTags[id]?.let { testTag(it) } ?: this

@Composable
private fun ReaderSideButton(item: ReaderSettingsPage, novel: Boolean, onClick: () -> Unit) {
    val modifier = Modifier.readerToolTag(item.id)
    if (!novel && (item.id == ReaderSection.PREVIOUS || item.id == ReaderSection.NEXT)) {
        ReaderTextTool(item, modifier, onClick)
    } else {
        RavenIconButton(
            icon = item.icon, contentDescription = item.title, onClick = onClick,
            modifier = modifier, enabled = item.enabled,
        )
    }
}

@Composable
private fun ReaderTextTool(item: ReaderSettingsPage, modifier: Modifier, onClick: () -> Unit) {
    RavenTextButton(
        text = item.title, onClick = onClick, enabled = item.enabled, modifier = modifier,
        contentPadding = PaddingValues(horizontal = 2.dp), accent = false,
    )
}
