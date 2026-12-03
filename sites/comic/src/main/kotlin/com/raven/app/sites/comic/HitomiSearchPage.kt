package com.raven.app.sites.comic

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class HitomiSearchPage(val ids: List<Int>, val totalCount: Int = ids.size)

internal suspend fun pageHitomiExclusions(
    orderedIndex: ByteArray?,
    languageIndexes: List<IntArray>,
    excluded: Set<Int>,
    offset: Int,
    pageSize: Int,
    oldest: Boolean,
): HitomiSearchPage {
    val window = MatchWindow(offset, pageSize)
    val context = currentCoroutineContext()
    if (orderedIndex != null) {
        HitomiProtocol.forEachRankedId(orderedIndex, reverse = oldest) { index, id ->
            if ((index and 0xFFF) == 0) context.ensureActive()
            if (id !in excluded && (languageIndexes.isEmpty() || languageIndexes.any { it.binarySearch(id) >= 0 })) {
                window.add(id)
            }
        }
    } else {
        // Merge the sorted language indexes in place. Overlapping indexes can list the same ID.
        val positions = IntArray(languageIndexes.size) { index ->
            if (oldest) 0 else languageIndexes[index].lastIndex
        }
        val step = if (oldest) 1 else -1
        var previousId = 0
        var visited = 0
        while (true) {
            if ((visited++ and 0xFFF) == 0) context.ensureActive()
            var nextLanguage = -1
            var nextId = 0
            for (index in languageIndexes.indices) {
                val ids = languageIndexes[index]
                val position = positions[index]
                if (position !in ids.indices) continue
                val id = ids[position]
                if (nextLanguage < 0 || (if (oldest) id < nextId else id > nextId)) {
                    nextId = id
                    nextLanguage = index
                }
            }
            if (nextLanguage < 0) break
            positions[nextLanguage] += step
            if (nextId != previousId && nextId !in excluded) window.add(nextId)
            previousId = nextId
        }
    }
    return window.toPage()
}

private class MatchWindow(private val offset: Int, pageSize: Int) {
    private val end = offset + pageSize
    private val ids = ArrayList<Int>(pageSize)
    private var count = 0

    fun add(id: Int) {
        if (count >= offset && count < end) ids.add(id)
        count++
    }

    fun toPage() = HitomiSearchPage(ids, count)
}
