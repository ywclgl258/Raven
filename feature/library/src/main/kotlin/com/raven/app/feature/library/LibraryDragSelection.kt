package com.raven.app.feature.library

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.ui.Modifier
import com.raven.app.core.designsystem.component.computeDragSelectRange
import com.raven.app.core.designsystem.component.ravenDragMultiSelect

/**
 * Key-mapped [ravenDragMultiSelect] helpers that ignore non-selectable header items
 * and emit selected key ranges from [orderedKeys].
 */
internal fun Modifier.libraryStaggeredDragSelect(
    staggeredGridState: LazyStaggeredGridState,
    orderedKeys: List<String>,
    keyResolver: (Any) -> String? = { it as? String },
    enabled: Boolean = true,
    onSelectKeys: (List<String>) -> Unit,
): Modifier {
    val indexByKey = orderedKeys.withIndex().associate { it.value to it.index }
    return ravenDragMultiSelect(
        enabled = enabled && orderedKeys.isNotEmpty(),
        itemIndexAtPosition = { offset ->
            val x = offset.x.toInt()
            val y = offset.y.toInt()
            val hitKey = staggeredGridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                x in item.offset.x until (item.offset.x + item.size.width) &&
                    y in item.offset.y until (item.offset.y + item.size.height)
            }?.key ?: return@ravenDragMultiSelect null
            val resolved = keyResolver(hitKey) ?: return@ravenDragMultiSelect null
            indexByKey[resolved]
        },
        onDragStart = { anchor ->
            orderedKeys.getOrNull(anchor)?.let { onSelectKeys(listOf(it)) }
        },
        onDragRangeChanged = { anchor, current ->
            val range = computeDragSelectRange(anchor, current)
            val slice = range.mapNotNull { orderedKeys.getOrNull(it) }
            if (slice.isNotEmpty()) onSelectKeys(slice)
        },
    )
}

internal fun Modifier.libraryListDragSelect(
    listState: LazyListState,
    orderedKeys: List<String>,
    keyResolver: (Any) -> String? = { it as? String },
    enabled: Boolean = true,
    onSelectKeys: (List<String>) -> Unit,
): Modifier {
    val indexByKey = orderedKeys.withIndex().associate { it.value to it.index }
    return ravenDragMultiSelect(
        enabled = enabled && orderedKeys.isNotEmpty(),
        itemIndexAtPosition = { offset ->
            val y = offset.y.toInt()
            val hitKey = listState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                y in item.offset until (item.offset + item.size)
            }?.key ?: return@ravenDragMultiSelect null
            val resolved = keyResolver(hitKey) ?: return@ravenDragMultiSelect null
            indexByKey[resolved]
        },
        onDragStart = { anchor ->
            orderedKeys.getOrNull(anchor)?.let { onSelectKeys(listOf(it)) }
        },
        onDragRangeChanged = { anchor, current ->
            val range = computeDragSelectRange(anchor, current)
            val slice = range.mapNotNull { orderedKeys.getOrNull(it) }
            if (slice.isNotEmpty()) onSelectKeys(slice)
        },
    )
}

internal fun Modifier.libraryGridDragSelect(
    gridState: LazyGridState,
    orderedKeys: List<String>,
    keyResolver: (Any) -> String? = { it as? String },
    enabled: Boolean = true,
    onSelectKeys: (List<String>) -> Unit,
): Modifier {
    val indexByKey = orderedKeys.withIndex().associate { it.value to it.index }
    return ravenDragMultiSelect(
        enabled = enabled && orderedKeys.isNotEmpty(),
        itemIndexAtPosition = { offset ->
            val x = offset.x.toInt()
            val y = offset.y.toInt()
            val hitKey = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                x in item.offset.x until (item.offset.x + item.size.width) &&
                    y in item.offset.y until (item.offset.y + item.size.height)
            }?.key ?: return@ravenDragMultiSelect null
            val resolved = keyResolver(hitKey) ?: return@ravenDragMultiSelect null
            indexByKey[resolved]
        },
        onDragStart = { anchor ->
            orderedKeys.getOrNull(anchor)?.let { onSelectKeys(listOf(it)) }
        },
        onDragRangeChanged = { anchor, current ->
            val range = computeDragSelectRange(anchor, current)
            val slice = range.mapNotNull { orderedKeys.getOrNull(it) }
            if (slice.isNotEmpty()) onSelectKeys(slice)
        },
    )
}
