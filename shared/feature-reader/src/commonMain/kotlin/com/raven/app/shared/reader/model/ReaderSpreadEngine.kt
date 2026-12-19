package com.raven.app.shared.reader.model

/**
 * Pure pagination and 4-mode spread builder for `:shared:feature-reader`.
 * Matches v1 conventions:
 * - `combineCover = false` keeps page index 0 solo in [ReaderMode.SPREAD].
 * - `spreadSoloWidePages = true` keeps wide pages (`width > height`) solo, and prevents a
 *   normal page immediately before a wide page from pairing with it.
 * - `spreadPageOffset > 0` keeps the leading `offset` pages solo before starting spread pairing.
 */
object ReaderSpreadEngine {

    fun buildSlots(
        pages: List<ReaderPageItem>,
        prefs: ReaderPreferencesState,
    ): List<ReaderSpreadSlot> {
        if (pages.isEmpty()) return emptyList()
        if (prefs.mode != ReaderMode.SPREAD) {
            return pages.map { page -> ReaderSpreadSlot.Single(page) }
        }
        val offset = prefs.spreadPageOffset.coerceAtLeast(0).coerceAtMost(pages.size)
        val soloFirstIndex = when {
            offset > 0 -> offset
            !prefs.combineCover -> 1
            else -> 0
        }
        val result = ArrayList<ReaderSpreadSlot>(pages.size)
        var cursor = 0
        while (cursor < pages.size) {
            val current = pages[cursor]
            val isForcedSolo = cursor < soloFirstIndex
            val isCurrentWide = prefs.spreadSoloWidePages && current.isWide
            val next = pages.getOrNull(cursor + 1)
            val isNextWide = next != null && prefs.spreadSoloWidePages && next.isWide

            if (isForcedSolo || isCurrentWide || next == null || isNextWide) {
                result.add(ReaderSpreadSlot.Single(current))
                cursor += 1
            } else {
                result.add(ReaderSpreadSlot.Double(leading = current, trailing = next))
                cursor += 2
            }
        }
        return result
    }

    fun pageToSlotIndex(slots: List<ReaderSpreadSlot>, pageIndex: Int): Int {
        if (slots.isEmpty()) return 0
        val found = slots.indexOfFirst { slot -> slot.pages.any { it.index == pageIndex } }
        return if (found >= 0) found else 0
    }

    fun slotToLeadPageIndex(slots: List<ReaderSpreadSlot>, slotIndex: Int): Int {
        if (slots.isEmpty()) return 0
        val safeSlot = slotIndex.coerceIn(0, slots.lastIndex)
        return slots[safeSlot].pages.first().index
    }

    fun nextSlot(currentSlot: Int, slotCount: Int): Int {
        if (slotCount <= 0) return 0
        return (currentSlot + 1).coerceIn(0, slotCount - 1)
    }

    fun previousSlot(currentSlot: Int, slotCount: Int): Int {
        if (slotCount <= 0) return 0
        return (currentSlot - 1).coerceIn(0, slotCount - 1)
    }
}
