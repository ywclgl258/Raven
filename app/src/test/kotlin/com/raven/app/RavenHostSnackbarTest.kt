package com.raven.app

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RavenHostSnackbarTest {
    @Test
    fun newErrorDismissesVisibleNoticeWithoutRunningItsAction() = runTest {
        val hostState = SnackbarHostState()
        val notices = collectNotices(hostState)
        val actions = mutableListOf<String>()

        assertTrue(notices.tryEmit(actionNotice("Open settings", actions)))
        runCurrent()
        assertEquals("Open settings", hostState.currentSnackbarData?.visuals?.message)

        assertTrue(notices.tryEmit(HostNotice("Latest error", duration = SnackbarDuration.Indefinite)))
        runCurrent()
        assertEquals("Latest error", hostState.currentSnackbarData?.visuals?.message)
        assertTrue(actions.isEmpty())
    }

    @Test
    fun latestNoticeReplacesQueuedErrorsAndDismissalDoesNotInvokeActions() = runTest {
        val hostState = SnackbarHostState()
        val notices = collectNotices(hostState)
        val actions = mutableListOf<String>()

        assertTrue(notices.tryEmit(actionNotice("Open settings", actions)))
        runCurrent()
        val visibleNotice = checkNotNull(hostState.currentSnackbarData)
        assertEquals("Open settings", visibleNotice.visuals.message)

        assertTrue(notices.tryEmit(actionNotice("Stale error", actions)))
        assertTrue(notices.tryEmit(actionNotice("Latest error", actions)))
        // Accept the visible action before the scheduler runs the notice collector again.
        visibleNotice.performAction()
        runCurrent()

        val latestNotice = checkNotNull(hostState.currentSnackbarData)
        assertEquals("Latest error", latestNotice.visuals.message)
        assertEquals(listOf("Open settings"), actions)

        latestNotice.dismiss()
        runCurrent()
        assertNull(hostState.currentSnackbarData)
        assertEquals(listOf("Open settings"), actions)
    }

    private fun TestScope.collectNotices(hostState: SnackbarHostState): MutableSharedFlow<HostNotice> {
        val notices = MutableSharedFlow<HostNotice>(extraBufferCapacity = 4)
        backgroundScope.launch { hostState.collectHostNotices(notices) }
        runCurrent()
        return notices
    }

    private fun actionNotice(message: String, actions: MutableList<String>) = HostNotice(
        message = message,
        actionLabel = "View",
        duration = SnackbarDuration.Indefinite,
    ) { actions.add(message) }
}
