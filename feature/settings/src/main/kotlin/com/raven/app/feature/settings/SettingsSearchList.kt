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
import com.raven.app.core.designsystem.component.RavenSearchTopBarState
import com.raven.app.core.designsystem.component.RavenSearchTopBarStyle
import com.raven.app.core.designsystem.component.ravenDismissImeOnScroll
import com.raven.app.core.designsystem.component.rememberRavenTopBarScrollFraction
import com.raven.app.core.designsystem.icon.RavenIcons
import com.raven.app.core.designsystem.theme.LocalRavenColors
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.RowScope

@Composable
internal fun SettingsSearchList(
    state: SettingsSearchListState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    appearance: SettingsSearchListAppearance,
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val colors = LocalRavenColors.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val scrollFraction by rememberRavenTopBarScrollFraction(listState = listState)
    val defaultTopInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 60.dp
    var measuredBar by remember { mutableStateOf(0.dp) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val effectiveExpanded = expanded || state.query.isNotEmpty()

    Box(modifier.fillMaxSize().background(colors.canvas).then(appearance.containerModifier)) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = (measuredBar.takeIf { it > 0.dp } ?: defaultTopInset) + 14.dp,
                bottom = appearance.bottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(appearance.spacing),
            modifier = Modifier.fillMaxSize().ravenDismissImeOnScroll().then(appearance.listModifier),
            content = content,
        )
        RavenExpandableSearchTopBar(
            state = RavenSearchTopBarState(
                title = state.title,
                subtitle = state.subtitle,
                searchQuery = state.query,
                onSearchQueryChange = state.onQueryChange,
                searchExpanded = effectiveExpanded,
                onSearchExpandedChange = { expanded = it },
                searchPlaceholder = state.placeholder,
            ),
            style = RavenSearchTopBarStyle(
                frostedFraction = if (effectiveExpanded) 1f else scrollFraction,
                navigationIcon = {
                    RavenIconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag(appearance.backTag),
                        contentDescription = "返回",
                    ) {
                        Icon(RavenIcons.AutoMirrored.ArrowBack, contentDescription = null, tint = colors.inkPrimary)
                    }
                },
                actions = actions,
            ),
            modifier = Modifier.align(Alignment.TopCenter).then(appearance.searchModifier).onSizeChanged { size ->
                if (size.height > 0) measuredBar = with(density) { size.height.toDp() }
            },
        )
    }
}
