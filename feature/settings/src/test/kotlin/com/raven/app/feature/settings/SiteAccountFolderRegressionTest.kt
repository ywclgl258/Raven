package com.raven.app.feature.settings

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SiteAccountFolderRegressionTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeShortcutLoadsFoldersOnlyForSignedInSessions() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        val requests = mutableListOf<Int>()
        val plugin = folderPlugin(original, store, list = { page ->
            requests += page
            AccountFolderPage(listOf(AccountFolder("f-$page", "Page $page")), page, more = false)
        })
        fun open() = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value, openFolders = true), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        open()
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        store.saveBearerToken(original.id, "fixture", "A")
        val signedIn = open()
        advanceUntilIdle()
        assertEquals(listOf(1), requests)
        assertTrue(signedIn.uiState.value.folderPage != null)
    }

    @Test
    fun shortcutWaitsForCredentialLoginAndDoesNotReopenAfterCollapse() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        val requests = mutableListOf<Int>()
        val plugin = folderPlugin(original, store, list = { page ->
            requests += page
            AccountFolderPage(emptyList(), page, more = false)
        })
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value, openFolders = true), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        vm.onScreenResumed()
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        vm.updateUsername("A")
        vm.updatePassword("fixture")
        vm.loginWithCredentials()
        advanceUntilIdle()
        assertEquals(listOf(1), requests)
        assertEquals(1, vm.uiState.value.folderPage?.page)
        vm.loadFolders(0)
        vm.onScreenResumed()
        advanceUntilIdle()
        assertEquals(listOf(1), requests)
        assertEquals(null, vm.uiState.value.folderPage)
    }

    @Test
    fun shortcutWaitsForExternalLoginAndIsConsumedOnceOnResume() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        val requests = mutableListOf<Int>()
        val plugin = folderPlugin(original, store, list = { page ->
            requests += page
            AccountFolderPage(emptyList(), page, more = false)
        })
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value, openFolders = true), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        vm.onScreenResumed()
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        store.saveBearerToken(original.id, "fixture", "A")
        vm.onScreenResumed()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.folderPage?.page)
        vm.onScreenResumed()
        advanceUntilIdle()
        assertEquals(listOf(1), requests)
    }

    @Test
    fun lateCancellationCannotClearReopenedPageForSameSession() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        val cleanup = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        var calls = 0
        val plugin = folderPlugin(original, store, list = { page ->
            if (++calls == 1) {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { cleanup.await() }
                }
            }
            response.await()
            AccountFolderPage(listOf(AccountFolder("new", "New")), page, more = false)
        })
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value, openFolders = true), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        assertEquals(1, calls)
        vm.loadFolders(0)
        vm.loadFolders(1)
        advanceUntilIdle()
        assertEquals(2, calls)
        cleanup.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.folderLoadingPage)
        response.complete(Unit)
        advanceUntilIdle()
        assertEquals("New", vm.uiState.value.folderPage?.folders?.single()?.title)
        assertEquals(null, vm.uiState.value.folderLoadingPage)
    }

    @Test
    fun cancellingWhileListingFoldersRethrowsInsteadOfReportingFailure() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        val plugin = folderPlugin(original, store, list = { throw kotlinx.coroutines.CancellationException("cancelled mid-load") })
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()

        vm.loadFolders(1)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(null, state.folderErrorPage)
        assertEquals(null, state.folderErrorMessage)
        assertEquals(null, state.folderLoadingPage)
        assertEquals(null, state.folderPage)
    }

    @Test
    fun failingCurrentAuthStateBeforeListingFallsBackToSignedInIdentity() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        var failAuth = false
        val plugin = folderPlugin(original, store, list = { page ->
            AccountFolderPage(listOf(AccountFolder("f-$page", "Page $page")), page, more = false)
        }, onAuthRead = { if (failAuth) throw SiteException.Network("probe failed") })
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        val before = vm.uiState.value.authState
        assertTrue(before.isAuthenticated)

        failAuth = true
        vm.loadFolders(1)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(before, state.authState)
        assertEquals(1, state.folderErrorPage)
        assertEquals(null, state.folderPage)
        assertEquals("网络暂不可用，请稍后重试", state.folderErrorMessage)
        assertTrue(state.accountSections.isNotEmpty())
    }

    @Test
    fun failingCurrentAuthStateAfterListingFailureStillUsesFallbackIdentity() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        var reads = 0
        val plugin = folderPlugin(
            original = original,
            store = store,
            list = { throw SiteException.ParseError("site format changed", SiteId.IWARA) },
            onAuthRead = {
                reads++
                if (reads >= 3) throw IllegalStateException("probe broke")
            },
        )
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()

        vm.loadFolders(1)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(1, state.folderErrorPage)
        assertEquals("原站列表格式异常，请稍后重试", state.folderErrorMessage)
        assertTrue(state.authState.isAuthenticated)
        assertTrue(reads >= 2)
    }

    @Test
    fun folderErrorShowsReasonAndHidesDuplicatePreviousEntryForFailedPage() {
        val folderSection = AccountFolders(SiteId.IWARA, InMemorySiteSessionStore(), "播放列表", MediaKind.VIDEO, { _, _ ->
            error("unused")
        }, { _, _, _ -> error("unused") }).section
        val page1Fails2 = folderState(folderSection, page = 1, errorPage = 2, errorMessage = null)
        val page2Fails3 = folderState(folderSection, page = 2, errorPage = 3, errorMessage = "")
        val page2Fails1 = folderState(folderSection, page = 2, errorPage = 1, errorMessage = "原站列表格式异常，请稍后重试")
        var current by mutableStateOf(page1Fails2)
        val retried = mutableListOf<Int>()
        composeRule.setContent {
            LazyColumn {
                accountLists(uiState = current, onOpen = {}, onFolders = { retried += it })
            }
        }

        composeRule.onNodeWithTag("account_folder_retry").assertExists().performClick()
        assertEquals(listOf(2), retried)
        composeRule.onAllNodesWithTag("account_folder_retry").assertCountEquals(1)
        composeRule.onNodeWithTag("account_previous").assertDoesNotExist()

        current = page2Fails3
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_previous").assertExists()
        composeRule.onNodeWithText("未能读取原站分组，请稍后重试", substring = true).assertExists()
        composeRule.onAllNodesWithTag("account_folder_retry").assertCountEquals(1)

        current = page2Fails1
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("account_previous").assertDoesNotExist()
        composeRule.onNodeWithText("原站列表格式异常，请稍后重试", substring = true).assertExists()

        current = page2Fails1.copy(
            folderErrorPage = null,
            folderErrorMessage = null,
        )
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("account_folder_retry").assertCountEquals(0)
        composeRule.onNodeWithTag("account_previous").assertExists()
    }

    private fun folderState(
        section: SiteSectionSpec,
        page: Int,
        errorPage: Int,
        errorMessage: String?,
    ) = SiteAccountUiState(
        siteId = SiteId.IWARA,
        site = SiteDescriptor(
            id = SiteId.IWARA,
            displayName = "Iwara",
            shortName = "Iwara",
            primaryKind = MediaKind.VIDEO,
            defaultHost = "www.iwara.tv",
            sections = folderSections,
        ),
        authState = AuthState(isAuthenticated = true, epoch = 3),
        folderSection = section,
        folderPage = AccountFolderPage(
            folders = listOf(AccountFolder("f-${page * 2}", "Page 2 Folder"), AccountFolder("f-${page * 2 + 1}", "Page 3 Folder")),
            page = page,
            more = page == 1,
        ),
        folderErrorPage = errorPage,
        folderErrorMessage = errorMessage,
    )

    private fun folderPlugin(
        original: SitePlugin,
        store: InMemorySiteSessionStore,
        list: suspend (Int) -> AccountFolderPage,
        onAuthRead: () -> Unit = {},
    ): SitePlugin = object : SitePlugin by original {
        override val descriptor = original.descriptor.copy(sections = folderSections)
        override val authProvider = object : AuthProvider by original.authProvider {
            override val mode = AuthMode.JwtBearer

            override suspend fun loginWithCredentials(username: String, password: String): AuthState {
                store.saveBearerToken(id, "fixture", username)
                return currentAuthState()
            }

            override suspend fun currentAuthState(): AuthState {
                onAuthRead()
                return AuthState(
                    store.hasSession(id),
                    store.getUsername(id),
                    store.authEpoch(id),
                    sessionExpired = store.sessionExpired(id),
                )
            }
        }
        override val accountFolders = AccountFolders(id, store, "播放列表", MediaKind.VIDEO, { page, _ ->
            list(page)
        }, { _, _, _ -> error("No private prefetch") })
    }

    private companion object {
        private val folderSections = listOf(
            SiteSectionSpec("favorites", "收藏", requiresAuth = true, accountList = SiteAccountList.FAVORITES),
            SiteSectionSpec("likes", "喜欢", requiresAuth = true, accountList = SiteAccountList.LIKES),
        )
    }
}
