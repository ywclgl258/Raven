package com.raven.app.feature.reader

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.raven.app.core.database.LocalCommentLikes
import com.raven.app.core.model.SiteId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalCommentLikesTest {
    @get:Rule val directory = TemporaryFolder()

    private suspend fun withStore(block: suspend (LocalCommentLikes) -> Unit) {
        val job = SupervisorJob()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
            directory.root.resolve("comment_likes.preferences_pb")
        }
        try {
            block(LocalCommentLikes(store))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun reopeningRestoresOnlyTheSameSiteAndDiscussion() = runBlocking {
        val group = LocalCommentLikes.group(SiteId.MANGACOPY, false, "work")
        withStore { it.toggle(group, "9") }
        withStore { assertEquals(setOf("9"), it.observe(group).first()) }
        listOf(
            LocalCommentLikes.group(SiteId.MANGACOPY, true, "work"),
            LocalCommentLikes.group(SiteId.MANGACOPY, false, "other"),
            LocalCommentLikes.group(SiteId.COPYNOVEL, false, "work"),
        ).forEach { other -> withStore { assertTrue(it.observe(other).first().isEmpty()) } }
    }
}
