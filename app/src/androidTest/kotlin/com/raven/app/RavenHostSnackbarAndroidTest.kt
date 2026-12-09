package com.raven.app

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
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
        val now = System.currentTimeMillis()
        val fixtures = (1..48).map { index ->
            WatchProgress(
                siteId = SiteId.IWARA,
                mediaId = "$id-$index",
                // The fixture URL must belong to the fixture's own site: the backup validator
                // rejects cross-site work addresses, and this row survives the test's cleanup
                // when the undo action writes it back asynchronously.
                url = "https://www.iwara.tv/video/$id-$index",
                title = "History fixture ${id.take(8)} $index",
                positionMs = 8_500,
                durationMs = 60_000,
                updatedAt = now - index,
            )
        }
        val fixture = fixtures[32]
        try {
            runBlocking { fixtures.forEach { history.saveWatchProgress(it) } }
            val intent = MainActivityIntentContract.createNavigateIntent(context, RavenRoute.History)
            ActivityScenario.launch<MainActivity>(intent).use {
                val firstItem = compose.onNodeWithText(fixtures.first().title)
                compose.waitUntil(15_000) { firstItem.isDisplayed() }
                val target = hasText(fixture.title)
                val list = compose.onNode(
                    hasAnyAncestor(hasTestTag("history_screen")) and
                        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                )
                val remove = compose.onNode(hasContentDescription("删除历史") and hasAnyAncestor(target))
                check(!remove.isDisplayed())
                list.performScrollToNode(target)
                // Activate via semantics so the check tracks behaviour, not touch geometry
                // (the floating scroll-to-top button can overlap the bottom row's trailing icon).
                remove.assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
                // Wait for the row to leave the database before expecting its snackbar; SnackbarDuration.Long is 10s.
                compose.waitUntil(10_000) {
                    runBlocking { history.getWatchProgress(fixture.siteId, fixture.mediaId) } == null
                }
                val feedback = compose.onNodeWithText("已删除该条历史记录")
                val undo = compose.onNodeWithText("撤销")
                compose.waitUntil(10_000) { feedback.isDisplayed() && undo.isDisplayed() }
                undo.performSemanticsAction(SemanticsActions.OnClick)
                compose.waitUntil(5_000) {
                    runBlocking { history.getWatchProgress(fixture.siteId, fixture.mediaId) }?.positionMs == fixture.positionMs
                }
                list.performScrollToNode(target)
                remove.assertIsDisplayed()
            }
        } finally {
            runBlocking { fixtures.forEach { history.removeWatchProgress(it.siteId, it.mediaId) } }
        }
    }
}
