package com.raven.app

import android.content.Context
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.WatchProgress
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

class RavenHostSnackbarAndroidTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun undoInHistoryRestoresTheDeletedProgress() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val history = GlobalContext.get().get<HistoryRepository>()
        val id = UUID.randomUUID().toString()
        val fixture = WatchProgress(
            siteId = SiteId.IWARA,
            mediaId = id,
            url = "https://example.invalid/$id",
            title = "History fixture ${id.take(8)}",
            positionMs = 8_500,
            durationMs = 60_000,
            updatedAt = System.currentTimeMillis(),
        )
        try {
            runBlocking { history.saveWatchProgress(fixture) }
            val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.History)
            ActivityScenario.launch<MainActivity>(intent).use {
                val remove = compose.onNode(hasContentDescription("删除历史") and hasAnyAncestor(hasText(fixture.title)))
                compose.waitUntil(15_000) { remove.isDisplayed() }
                remove.performClick()
                val undo = compose.onNodeWithText("撤销")
                compose.waitUntil(5_000) { undo.isDisplayed() }
                check(runBlocking { history.getWatchProgress(fixture.siteId, id) } == null)
                undo.performClick()
                compose.waitUntil(5_000) {
                    remove.isDisplayed() &&
                        runBlocking { history.getWatchProgress(fixture.siteId, id) }?.positionMs == fixture.positionMs
                }
            }
        } finally {
            runBlocking { history.removeWatchProgress(fixture.siteId, id) }
        }
    }
}
