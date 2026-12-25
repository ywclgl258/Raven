package com.raven.app.core.database.repository

import com.raven.app.core.common.NativeTagDictionary
import com.raven.app.core.common.RustParsers
import com.raven.app.core.common.TagDictionary
import com.raven.app.core.database.FakeRavenDb
import com.raven.app.core.model.TagTranslationEntry
import com.raven.app.core.model.TagTranslationSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The community pack moves into the resident Rust index (op 76..=79) instead of the JVM
 * heap; the pure Kotlin layer stays the fallback.
 */
class TagDictionaryNativeHydrationTest {
    @Test
    fun communityRowsMoveIntoTheResidentIndex() = runTest {
        val db = FakeRavenDb()
        val runtimeDict = TagDictionary(mapOf("elf" to "精灵"))
        val repo = TagDictionaryRepository(
            tagTranslationDao = db.tagTranslations,
            transactionRunner = db.transactionRunner,
            runtimeDictionary = runtimeDict,
        )

        repo.replaceCommunityEntries(
            listOf(
                TagTranslationEntry(
                    namespace = "female",
                    rawSlug = "sole_female",
                    chineseName = "单女主",
                    source = TagTranslationSource.COMMUNITY_EHTAG,
                ),
                TagTranslationEntry(
                    namespace = "",
                    rawSlug = "stockings",
                    chineseName = "长筒袜",
                    source = TagTranslationSource.COMMUNITY_EHTAG,
                ),
            ),
        )

        assertEquals("单女主", runtimeDict.translate("female:sole_female"))
        assertEquals("长筒袜", runtimeDict.translate("stockings"))
        assertEquals(3, runtimeDict.size)
        if (RustParsers.available) {
            // The rows live in the resident index, not on the JVM heap.
            assertEquals(2, NativeTagDictionary.size())
        }
    }
}
