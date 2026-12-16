package com.raven.app.feature.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.raven.app.core.designsystem.component.RavenEmptyState
import com.raven.app.core.designsystem.component.RavenGroupedDivider
import com.raven.app.core.designsystem.component.RavenGroupedRow
import com.raven.app.core.designsystem.component.RavenGroupedSection
import com.raven.app.core.designsystem.component.RavenListDetailItem
import com.raven.app.core.designsystem.component.RavenListDetailLayout
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.component.RavenSearchField
import com.raven.app.core.designsystem.component.RavenSnackbarHost
import com.raven.app.core.designsystem.component.rememberRavenListDetailMetrics
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import java.util.Locale
import kotlinx.coroutines.flow.filterNotNull

@Composable
internal fun SettingsPageLayout(
    content: SettingsListContent,
    modifier: Modifier,
    selectedGroup: SettingsGroup?,
    onSelectGroup: (SettingsGroup?) -> Unit,
) {
    val directoryState = rememberLazyListState()
    val sidebarState = rememberLazyListState()
    val detailState = rememberLazyListState()
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val isDecoy = content.uiState.isDecoySession
    var query by rememberSaveable { mutableStateOf("") }
    val siteKeywords = remember(content.uiState.authSites, content.uiState.allSites) {
        buildString {
            content.uiState.authSites.forEach { entry ->
                append(' ').append(entry.descriptor.displayName)
                append(' ').append(entry.descriptor.shortName)
                append(' ').append(entry.descriptor.defaultHost)
                append(' ').append(entry.descriptor.id.value)
            }
            content.uiState.allSites.forEach { site ->
                append(' ').append(site.displayName)
                append(' ').append(site.shortName)
                append(' ').append(site.defaultHost)
                append(' ').append(site.id.value)
            }
        }
    }
    val matches = remember(query, isDecoy, context, siteKeywords) {
        val extra = if (siteKeywords.isBlank()) emptyMap() else mapOf(SettingsSection.ACCOUNTS to siteKeywords)
        filterSettingsSections(query, isDecoy, context::getString, extra)
    }
    val groups = remember(matches) { matches.map { it.group }.distinct() }
    val changeQuery: (String) -> Unit = {
        query = it
        directoryState.requestScrollToItem(0)
        sidebarState.requestScrollToItem(0)
        detailState.requestScrollToItem(0)
    }
    val select: (SettingsGroup) -> Unit = {
        focus.clearFocus()
        onSelectGroup(it)
        detailState.requestScrollToItem(0)
    }
    SettingsFeedbackEffect(content)
    BoxWithConstraints(modifier.fillMaxSize().background(LocalRavenColors.current.canvas).testTag("settings_screen")) {
        val expanded = rememberRavenListDetailMetrics().expanded
        val compactGroup = selectedGroup.takeUnless { expanded || query.isNotBlank() }
        val active = if (expanded) selectedGroup?.takeIf { it in groups } ?: groups.firstOrNull() else compactGroup
        val back: () -> Unit = {
            focus.clearFocus()
            when {
                query.isNotEmpty() -> changeQuery("")
                compactGroup != null -> onSelectGroup(null)
                else -> content.navigator.navigateBack()
            }
        }
        BackHandler(enabled = compactGroup != null || query.isNotEmpty(), onBack = back)
        Column {
            SettingsTopBar(stringResource(compactGroup?.title(isDecoy) ?: R.string.settings_title), back)
            RavenListDetailLayout(
                listPane = {
                    SettingsSidebar(groups, active, isDecoy, select, sidebarState, query, changeQuery)
                },
            ) {
                SettingsDetailList(
                    content = content,
                    sections = if (active == null) matches else matches.filter { it.group == active },
                    showDirectory = !expanded && compactGroup == null,
                    onSelect = select,
                    state = if (expanded || compactGroup != null) detailState else directoryState,
                    query = query,
                    onQueryChange = changeQuery,
                )
            }
        }
        RavenSnackbarHost(hostState = content.snackbarHost, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun SettingsFeedbackEffect(content: SettingsListContent) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val extras by rememberUpdatedState(content.actions.extras)
    val feedback = extras.feedback
    val host = content.snackbarHost
    LaunchedEffect(lifecycle, feedback, host) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            feedback.filterNotNull().collect { item ->
                host.showSnackbar(item.message, duration = SnackbarDuration.Short)
                extras.onDismissFeedback(item.id)
            }
        }
    }
}

@Composable
private fun SettingsDetailList(
    content: SettingsListContent,
    sections: List<SettingsSection>,
    showDirectory: Boolean,
    onSelect: (SettingsGroup) -> Unit,
    state: LazyListState,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    val isDecoy = content.uiState.isDecoySession
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = RavenSpacing.PageBottom),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().testTag("settings_list"),
        ) {
            if (showDirectory) settingsSearchBar(query, onQueryChange)
            if (showDirectory && query.isBlank()) {
                items(settingsDirectory, key = { it.first().tag }, contentType = { "categories" }) { groups ->
                    SettingsCategoryCard(groups, content.uiState, onSelect)
                }
            } else {
                val activeContent = if (query == content.searchQuery) content else SettingsListContent(
                    uiState = content.uiState,
                    navigator = content.navigator,
                    actions = content.actions,
                    onOpenSheet = content.onOpenSheet,
                    accountsExpanded = content.accountsExpanded,
                    onExpandAccounts = content.onExpandAccounts,
                    upscale = content.upscale,
                    snackbarHost = content.snackbarHost,
                    searchQuery = query,
                )
                settingsSections(activeContent, sections, showDirectory, query, onQueryChange)
            }
        }
        RavenScrollToTopButton(
            listState = state,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 22.dp),
        )
    }
}

@Composable
private fun SettingsCategoryCard(
    groups: List<SettingsGroup>,
    uiState: SettingsUiState,
    onSelect: (SettingsGroup) -> Unit,
) {
    val isDecoy = uiState.isDecoySession
    RavenGroupedSection {
        groups.forEachIndexed { index, group ->
            if (index > 0) RavenGroupedDivider(insetWithIcon = true)
            RavenGroupedRow(
                title = stringResource(group.title(isDecoy)),
                subtitle = stringResource(group.hint(isDecoy)),
                value = group.statusValue(uiState),
                icon = group.icon(),
                showChevron = true,
                onClick = { onSelect(group) },
                modifier = Modifier.testTag(group.tag),
            )
        }
    }
}

@Composable
private fun SettingsSidebar(
    groups: List<SettingsGroup>,
    selected: SettingsGroup?,
    isDecoy: Boolean,
    onSelect: (SettingsGroup) -> Unit,
    state: LazyListState,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxSize().testTag("settings_category_list"),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        settingsSearchBar(query, onQueryChange)
        items(groups, key = { it.tag }, contentType = { "category" }) { group ->
            RavenListDetailItem(
                label = stringResource(group.title(isDecoy)),
                selected = selected == group,
                onClick = { onSelect(group) },
                modifier = Modifier.testTag(group.tag),
            )
        }
    }
}

private fun LazyListScope.settingsSearchBar(query: String, onQueryChange: (String) -> Unit) {
    item(key = "search", contentType = "search") {
        val focus = LocalFocusManager.current
        RavenSearchField(
            query = query,
            onQueryChange = onQueryChange,
            onSearch = { focus.clearFocus() },
            placeholder = stringResource(R.string.settings_search_hint),
            modifier = Modifier.testTag("settings_search_field"),
        )
    }
}

private fun LazyListScope.settingsSections(
    content: SettingsListContent,
    sections: List<SettingsSection>,
    showCategory: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
) {
    if (sections.isEmpty()) {
        item(key = "empty", contentType = "empty") {
            RavenEmptyState(
                title = stringResource(R.string.settings_no_results),
                message = stringResource(R.string.settings_search_suggestion),
                icon = RavenIcons.Outlined.Search,
                actionLabel = stringResource(R.string.settings_clear_search),
                onActionClick = { onQueryChange("") },
                modifier = Modifier.testTag("settings_search_empty"),
            )
        }
        return
    }
    items(sections, key = { it.name }, contentType = { "section" }) { section ->
        val colors = LocalRavenColors.current
        val heading = stringResource(section.title)
        val title = if (showCategory) {
            val category = stringResource(section.group.title(content.uiState.isDecoySession))
            stringResource(R.string.settings_result_title, category, heading)
        } else heading
        if (query.isNotBlank()) {
            androidx.compose.foundation.layout.Column {
                androidx.compose.material3.Text(
                    text = highlightSearchMatch(title, query, colors.crimsonText),
                    style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                    color = colors.inkSecondary,
                    modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                )
                RavenGroupedSection(footer = section.footer?.let { stringResource(it) }) {
                    section.rows(content)
                }
            }
        } else {
            RavenGroupedSection(title = title, footer = section.footer?.let { stringResource(it) }) {
                section.rows(content)
            }
        }
    }
}

private fun highlightSearchMatch(
    text: String,
    query: String,
    highlightColor: androidx.compose.ui.graphics.Color,
): AnnotatedString {
    val terms = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (terms.isEmpty()) return AnnotatedString(text)
    val lower = text.lowercase(Locale.ROOT)
    return buildAnnotatedString {
        append(text)
        terms.forEach { term ->
            var from = 0
            while (true) {
                val idx = lower.indexOf(term, from)
                if (idx < 0) break
                addStyle(SpanStyle(color = highlightColor, fontWeight = FontWeight.SemiBold), idx, idx + term.length)
                from = idx + term.length
            }
        }
    }
}
