@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.raven.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenExpandableSearchTopBar
import com.raven.app.core.designsystem.component.RavenIconButton
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.unit.Dp

@Composable
internal fun SettingsSearchList(
    title: String,
    subtitle: String,
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    onBack: () -> Unit,
    backTag: String,
    modifier: Modifier,
    containerModifier: Modifier,
    listModifier: Modifier,
    spacing: Dp,
    bottomPadding: Dp,
    searchModifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scrollFraction by rememberRavenTopBarScrollFraction(listState = listState)
    val defaultTopInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 60.dp
    var measuredBar by remember { mutableStateOf(0.dp) }
    var expanded by rememberSaveable { mutableStateOf(query.isNotEmpty()) }
    LaunchedEffect(query) { if (query.isNotEmpty()) expanded = true }

    Box(modifier.fillMaxSize().background(colors.canvas).then(containerModifier)) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = (measuredBar.takeIf { it > 0.dp } ?: defaultTopInset) + 14.dp,
                bottom = bottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(spacing),
            modifier = Modifier.fillMaxSize().then(listModifier),
            content = content,
        )
        RavenExpandableSearchTopBar(
            title = title, subtitle = subtitle, searchQuery = query, onSearchQueryChange = onQueryChange,
            searchExpanded = expanded, onSearchExpandedChange = { expanded = it },
            searchPlaceholder = placeholder, frostedFraction = if (expanded) 1f else scrollFraction,
            navigationIcon = {
                RavenIconButton(
                    onClick = onBack,
                    modifier = Modifier.testTag(backTag),
                    contentDescription = "返回",
                ) {
                    Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = null, tint = colors.inkPrimary)
                }
            },
            actions = actions,
            modifier = Modifier.align(Alignment.TopCenter).then(searchModifier).onSizeChanged { size ->
                if (size.height > 0) measuredBar = with(density) { size.height.toDp() }
            },
        )
    }
}
