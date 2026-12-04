package com.raven.app.feature.library

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import com.raven.app.core.designsystem.component.LocalTopDestinationReselectEvents
import com.raven.app.core.designsystem.component.RavenReselectScrollEffect

val LocalLibraryReselectEvents = LocalTopDestinationReselectEvents

@Composable
internal fun LibraryReselectScrollEffect(listState: LazyListState, enabled: Boolean = true) =
    RavenReselectScrollEffect(listState, enabled)

@Composable
internal fun LibraryReselectScrollEffect(staggeredGridState: LazyStaggeredGridState, enabled: Boolean = true) =
    RavenReselectScrollEffect(staggeredGridState, enabled)

@Composable
internal fun LibraryReselectScrollEffect(gridState: LazyGridState, enabled: Boolean = true) =
    RavenReselectScrollEffect(gridState, enabled)
