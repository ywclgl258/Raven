package com.raven.app.feature.reader

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raven.app.core.designsystem.component.RavenScrollToTopButton
import com.raven.app.core.designsystem.theme.RavenExtendedColors
import com.raven.app.core.designsystem.theme.RavenSpacing
import com.raven.app.core.model.TagRef

@Composable
internal fun GalleryWideDetail(
    listState: LazyListState,
    leftPaneScrollState: ScrollState,
    topContentInset: Dp,
    containerMaxWidth: Dp,
    allTags: List<TagRef>,
    tagsBlock: @Composable (Boolean) -> Unit,
    heroBlock: @Composable () -> Unit,
    detailBodyItems: LazyListScope.(Boolean) -> Unit,
    colors: RavenExtendedColors,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .testTag(ReaderTestTags.GALLERY_DETAIL_TWO_PANE),
    ) {
        // Left Fixed Pane: Cover + Primary/Secondary CTAs + Tag Summary
        Column(
            modifier = Modifier
                .width((containerMaxWidth * 0.38f).coerceIn(320.dp, 420.dp))
                .fillMaxHeight()
                .verticalScroll(leftPaneScrollState)
                .padding(bottom = RavenSpacing.PageBottom),
            verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
        ) {
            heroBlock()
            tagsBlock(true)
        }
        VerticalDivider(
            thickness = 0.5.dp,
            color = colors.hairline,
        )
        // Right Scrollable Pane: Description / Chapters / Previews / Comments / Similar
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = topContentInset + 16.dp, bottom = RavenSpacing.PageBottom),
                verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
            ) {
                detailBodyItems(false)
            }
            RavenScrollToTopButton(
                listState = listState,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 22.dp),
            )
        }
    }
}

@Composable
internal fun BoxScope.GalleryNarrowDetail(
    listState: LazyListState,
    heroBlock: @Composable () -> Unit,
    detailBodyItems: LazyListScope.(Boolean) -> Unit,
) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = RavenSpacing.PageBottom),
        verticalArrangement = Arrangement.spacedBy(RavenSpacing.Section),
    ) {
        item(key = "hero_header") {
            heroBlock()
        }
        detailBodyItems(true)
    }

    RavenScrollToTopButton(
        listState = listState,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 18.dp, bottom = 22.dp),
    )
}
