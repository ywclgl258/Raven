package com.raven.app.core.database.repository

import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TagTranslationSource
import org.junit.Assert.assertEquals
import org.junit.Test

class TagDictionaryBatchTest {
    @Test
    fun lastValidValueWinsAcrossBatchesWithoutMovingTheKey() {
        val rows = buildList {
            add(TagTranslationEntry(rawSlug = "-Color:Blue__Sky", chineseName = "旧", updatedAt = 30))
            repeat(2_100) { index ->
                add(TagTranslationEntry(rawSlug = "Test:tag-$index", chineseName = "标签$index", updatedAt = index.toLong()))
            }
            add(TagTranslationEntry(namespace = " CoLor ", rawSlug = "other: blue--sky", chineseName = " 新 ", intro = " 描述 "))
            add(TagTranslationEntry(rawSlug = "Color:Blue Sky", chineseName = "   "))
            add(TagTranslationEntry(rawSlug = "-___", chineseName = "无效"))
        }
        val result = prepareCommunityEntries(rows, now = 50L).toList()
        assertEquals(2_101, result.size)
        val first = result.first()
        assertEquals("color", first.namespace)
        assertEquals("blue sky", first.rawSlug)
        assertEquals("新", first.chineseName)
        assertEquals("描述", first.intro)
        assertEquals(50L, first.updatedAt)
        assertEquals(TagTranslationSource.COMMUNITY_EHTAG, first.source)
        assertEquals("tag 2099", result.last().rawSlug)
        assertEquals(2_099L, result.last().updatedAt)
    }

    @Test
    fun unrepresentableBatchRetainsJvmSemanticsWithoutAffectingNextBatch() {
        val rows = List(1_025) { index ->
            TagTranslationEntry(rawSlug = if (index == 0) "X\uD800" else "key-$index", chineseName = "标签")
        }
        val result = prepareCommunityEntries(rows, now = 1L)
        assertEquals(1_025, result.size)
        assertEquals("x\uD800", result.first().rawSlug)
        assertEquals("key 1024", result.last().rawSlug)
    }
}
