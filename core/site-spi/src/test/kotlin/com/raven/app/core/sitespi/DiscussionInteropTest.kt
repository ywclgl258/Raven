package com.raven.app.core.sitespi

import com.raven.app.core.common.RustParsers
import com.raven.app.core.model.CommentItem
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscussionInteropTest {
    @Test
    fun htmlCommentsDeduplicateBeforePaginationAndNeverMarkGeneratedIds() {
        val rows = (0..102).map {
            CommentItem(if (it == 2) "row:2" else it.toString(), "Author", "Body $it")
        }
        val comments = listOf(rows.first(), rows.first().copy(body = "duplicate")) + rows.drop(1)
        val page = comments.discussionPage("book", 0) { it != "3" }
        assertEquals(rows.take(100), page.comments)
        assertEquals(100, page.nextOffset)
        assertEquals(103, page.total)
        assertEquals(98, requireNotNull(page.targets).replyCounts.size)
        assertNull(comments.discussionPage("book", 100) { true }.nextOffset)
        if (RustParsers.available) {
            for (offset in listOf(0, 1, 100, 103, Int.MAX_VALUE)) {
                val expected = comments.discussionPage("book", offset) { true }.copy(targets = null)
                assertEquals(rows.drop(offset).take(100), expected.comments)
                assertEquals(expected, comments.nativeDiscussionPage(offset))
            }
        }
    }

    @Test
    fun sharedComicAndNovelCommentsPreserveReplyTargetsAndRawOffsets() = runTest {
        val payload = Json.parseToJsonElement(
            """{"total":30,"list":[null,{},{"comment":"  "},
              {"id":7,"comment":" value   here ","count":3,"parent_user_name":"甲","create_at":"now",
               "user":{"nickname":"作者","avatar":"https://media.example/1.png"}},
              {"content":" other ","uuid":"0","user_name":" B "},{"comment":"last"}]}""",
        ).jsonObject
        val records = requireNotNull(payload.safeArray("list"))
        for (feed in CopyCommentFeed.entries) {
            val expected = feed.kotlinDiscussion(records, 20, 30, "book")
            assertEquals("row:26", expected.comments.last().id)
            assertEquals(26, expected.nextOffset)
            assertEquals(CommentTargets("book", mapOf("7" to 3)), expected.targets)
            assertEquals("回复 @甲　value here", expected.comments.first().body)
            assertEquals(expected, feed.load(feed.owner, "book", 20) { _, _ -> payload })
            val other = if (feed.owner == SiteId.COPYNOVEL) SiteId.MANGACOPY else SiteId.COPYNOVEL
            assertNull(feed.load(other, "book", 20) { _, _ -> payload }.targets)
            if (RustParsers.available) {
                assertEquals(expected, feed.nativeDiscussion(records, 20, 30, "book"))
                assertEquals(feed.kotlinDiscussion(records, 20, 0, null), feed.nativeDiscussion(records, 20, 0, null))
            }
        }
    }
}
