package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.DirectoryEntry
import com.raven.app.core.model.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DirectoryFilterTest {
    @Test
    fun matchesKotlinCharacterFoldingInOrderWithoutMatchingUrls() {
        fun row(name: String, id: String) = DirectoryEntry(SiteId.IWARA, id, name, "https://example.test/aΣ")
        val entries = listOf(row("aςx", "one"), row("Other", "xaσz"), row("Other", "three"), row("aςx", "one"))
        assertSame(entries, entries.filterDirectory("  "))
        for (includeId in listOf(true, false)) {
            val expected = entries.filter {
                it.title.contains("AΣ", true) || (includeId && it.id.contains("AΣ", true))
            }
            assertEquals(expected, entries.filterDirectory(" AΣ ", includeId))
            if (RustParsers.available) assertEquals(expected, entries.nativeDirectoryFilter("AΣ", includeId))
        }
    }
}
