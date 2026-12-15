package com.raven.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.raven.app.core.model.SiteId
import com.raven.app.feature.reader.LocalCommentLikes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class LocalCommentLikesAndroidTest {
    @Test fun repeatedUpdatesAndRemovalPersistOnDevice() = runBlocking {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir
        val file = directory.resolve("${UUID.randomUUID()}.preferences_pb")
        val group = LocalCommentLikes.group(SiteId.MANGACOPY, true, "chapter")
        try {
            repeat(2) { pass ->
                val job = SupervisorJob()
                val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
                val likes = LocalCommentLikes(store)
                try {
                    if (pass == 0) {
                        likes.toggle(group, "1")
                        likes.toggle(group, "2")
                        assertEquals(setOf("1", "2"), likes.observe(group).first())
                        likes.toggle(group, "1")
                    }
                    assertEquals(setOf("2"), likes.observe(group).first())
                } finally {
                    job.cancelAndJoin()
                }
            }
        } finally {
            file.delete()
        }
    }
}
