package com.raven.app.core.designsystem.component

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.theme.LocalMotionReduced
import kotlinx.coroutines.launch

private const val DefaultOffsetThresholdPx = 280

@Composable
fun RavenScrollToTopButton(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    itemThreshold: Int = 1,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(listState, itemThreshold, offsetThresholdPx) {
        derivedStateOf {
            listState.firstVisibleItemIndex >= itemThreshold ||
                (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset > offsetThresholdPx)
        }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    listState.scrollToItem(0)
                } else {
                    if (listState.firstVisibleItemIndex > 18) {
                        listState.scrollToItem(12)
                    }
                    listState.animateScrollToItem(0)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun RavenScrollToTopButton(
    gridState: LazyGridState,
    modifier: Modifier = Modifier,
    itemThreshold: Int = 2,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(gridState, itemThreshold, offsetThresholdPx) {
        derivedStateOf {
            gridState.firstVisibleItemIndex >= itemThreshold ||
                (gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset > offsetThresholdPx)
        }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    gridState.scrollToItem(0)
                } else {
                    if (gridState.firstVisibleItemIndex > 24) {
                        gridState.scrollToItem(12)
                    }
                    gridState.animateScrollToItem(0)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun RavenScrollToTopButton(
    staggeredGridState: LazyStaggeredGridState,
    modifier: Modifier = Modifier,
    itemThreshold: Int = 2,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(staggeredGridState, itemThreshold, offsetThresholdPx) {
        derivedStateOf {
            staggeredGridState.firstVisibleItemIndex >= itemThreshold ||
                (
                    staggeredGridState.firstVisibleItemIndex == 0 &&
                        staggeredGridState.firstVisibleItemScrollOffset > offsetThresholdPx
                    )
        }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    staggeredGridState.scrollToItem(0)
                } else {
                    if (staggeredGridState.firstVisibleItemIndex > 24) {
                        staggeredGridState.scrollToItem(12)
                    }
                    staggeredGridState.animateScrollToItem(0)
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
fun RavenScrollToTopButton(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    offsetThresholdPx: Int = DefaultOffsetThresholdPx,
) {
    val scope = rememberCoroutineScope()
    val motionReduced = LocalMotionReduced.current
    val visible by remember(scrollState, offsetThresholdPx) {
        derivedStateOf { scrollState.value > offsetThresholdPx }
    }
    RavenScrollToTopButton(
        visible = visible,
        onClick = {
            scope.launch {
                if (motionReduced) {
                    scrollState.scrollTo(0)
                } else {
                    scrollState.animateScrollTo(0)
                }
            }
        },
        modifier = modifier,
    )
}
