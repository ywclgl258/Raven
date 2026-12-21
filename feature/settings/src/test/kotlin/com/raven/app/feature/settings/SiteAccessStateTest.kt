package com.raven.app.feature.settings

import com.raven.app.core.model.ComicLanguage
import com.raven.app.core.model.FeedPage
import com.raven.app.core.model.FeedRequest
import com.raven.app.core.model.HomeFeed
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.RavenRoute
import com.raven.app.core.model.SiteAccountList
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.model.SiteSectionSpec
import com.raven.app.core.sitespi.AccountFolder
import com.raven.app.core.sitespi.AccountFolderPage
import com.raven.app.core.sitespi.AccountFolders
import com.raven.app.core.sitespi.AuthMode
import com.raven.app.core.sitespi.AuthProvider
import com.raven.app.core.sitespi.AuthState
import com.raven.app.core.sitespi.FeedSource
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import com.raven.app.core.sitespi.SitePlugin
import com.raven.app.core.sitespi.SiteRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SiteAccessStateTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun automaticAgeConfirmationRequiresConsentAndRevocationRechecksTheSession() = runTest {
        val writes = mutableListOf<Boolean>()
        val provider = object : AuthProvider {
            override val mode = AuthMode.AgeConfirmation
            var state = AuthState(isAuthenticated = false)
            override suspend fun currentAuthState() = state
            override suspend fun confirmAge() = AuthState(isAuthenticated = true).also { state = it }
            override suspend fun setAutomaticAgeConfirmation(enabled: Boolean) {
                writes += enabled
                state = AuthState(isAuthenticated = enabled, automaticAgeConfirmation = enabled, epoch = state.epoch + 1)
            }
        }
        val frozen = stubPlugin(SiteId.COSPIE, "Cospie", "cospie.example", authProvider = provider)
        val plugin = stubPlugin(SiteId("agefixture"), "Age fixture", "age.example", authProvider = provider)
        val registry = SiteRegistry(listOf(frozen, plugin))
        val archived = SiteAccountViewModel(
            RavenRoute.SiteAccount(frozen.id.value), registry, mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        archived.confirmAge()
        advanceUntilIdle()
        assertFalse(provider.state.isAuthenticated)
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), registry, mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        vm.setAutomaticAgeConfirmation(true)
        advanceUntilIdle()
        assertTrue(writes.isEmpty())
        assertFalse(vm.uiState.value.supportsCredentialForm)
        assertFalse(vm.uiState.value.supportsCookieImport)
        vm.confirmAge()
        advanceUntilIdle()
        vm.setAutomaticAgeConfirmation(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.authState.automaticAgeConfirmation)
        vm.setAutomaticAgeConfirmation(false)
        advanceUntilIdle()
        assertEquals(listOf(true, false), writes)
        assertEquals(provider.state, vm.uiState.value.authState)
    }

    @Test
    fun onlyExplicitAccountFeedsAreShownForAnActiveSession() {
        val site = createTestSiteRegistry().require(SiteId.EHENTAI).descriptor
        val subscription = SiteSectionSpec("watched", "关注", requiresAuth = true, accountList = SiteAccountList.SUBSCRIPTIONS)
        val state = SiteAccountUiState(
            siteId = site.id,
            site = site.copy(sections = listOf(
                subscription, subscription.copy(id = "public", requiresAuth = false),
                subscription.copy(id = "directory", isDirectory = true), subscription.copy(id = "legacy", accountList = null),
            )),
            authState = AuthState(isAuthenticated = true),
        )
        assertEquals(listOf(subscription), state.accountSections)
        assertTrue(state.copy(isLoading = true).accountSections.isEmpty())
        assertTrue(state.copy(isSubmitting = true).accountSections.isEmpty())
        assertTrue(state.copy(authState = AuthState(false)).accountSections.isEmpty())
        assertTrue(state.copy(authState = AuthState(true, sessionExpired = true)).accountSections.isEmpty())
    }

    @Test
    fun readingAGroupIsExplicitAndChangingIdentityClearsItsNameAndInputs() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        var reads = 0
        val plugin = object : SitePlugin by original {
            override val descriptor = original.descriptor.copy(sections = listOf(
                SiteSectionSpec("favorites", "收藏", requiresAuth = true, accountList = SiteAccountList.FAVORITES),
            ))
            override val authProvider = object : AuthProvider by original.authProvider {
                override suspend fun currentAuthState() = AuthState(
                    store.hasSession(id), store.getUsername(id), store.authEpoch(id), sessionExpired = store.sessionExpired(id),
                )
            }
            override val accountFolders = AccountFolders(id, store, "播放列表", MediaKind.VIDEO, { page, _ ->
                reads++
                AccountFolderPage(listOf(AccountFolder("original", "Private")), page, more = page == 1)
            }, { _, _, _ -> error("No private prefetch") })
            override val feedSource = object : FeedSource {
                override suspend fun loadHome(language: ComicLanguage): HomeFeed = error("Use the account feed")
                override suspend fun loadFeed(request: FeedRequest): FeedPage {
                    assertEquals("favorites", request.section)
                    store.clearIfCurrent(id, store.authEpoch(id), expired = true)
                    throw SiteException.AuthRequired(siteId = id)
                }
            }
        }
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        assertEquals(0, reads)
        vm.loadFolders(1)
        vm.loadFolders(1)
        advanceUntilIdle()
        assertEquals(1, reads)
        assertEquals("Private", vm.uiState.value.folderPage?.folders?.single()?.title)
        vm.updatePassword("draft")
        vm.updateCookieInput("draft")
        store.saveBearerToken(plugin.id, "replacement", "B")
        vm.refreshAuthState()
        advanceUntilIdle()
        with(vm.uiState.value) {
            assertEquals(null, folderPage)
            assertEquals("B", usernameInput)
            assertTrue(passwordInput.isEmpty() && cookieInput.isEmpty())
        }
        vm.verifySiteAccess()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.authState.sessionExpired)
        assertTrue(vm.uiState.value.accountSections.isEmpty())
        assertTrue(vm.uiState.value.siteAccessStatus.orEmpty().contains("重新登录"))
    }

    @Test
    fun sharedLoginNeverProbesOrGrantsSiteAccessUntilRequested() = runTest {
        val shared = createTestSiteRegistry()
        val original = shared.require(SiteId.EXHENTAI)
        var identity = AuthState(isAuthenticated = true, epoch = 7)
        var failure: SiteException? = SiteException.AuthRequired("共享账号，本站暂未放行")
        var calls = 0
        val plugin = object : SitePlugin by original {
            override val descriptor = original.descriptor.copy(sections = listOf(
                SiteSectionSpec("watched", "我的关注", requiresAuth = true, accountList = SiteAccountList.SUBSCRIPTIONS),
            ))
            override val authProvider = object : AuthProvider by original.authProvider {
                override val requiresAuthGate = true
                override suspend fun currentAuthState() = identity
            }
            override val feedSource = object : FeedSource {
                override suspend fun loadHome(language: ComicLanguage): HomeFeed = error("Use the site's own feed")
                override suspend fun loadFeed(request: FeedRequest): FeedPage {
                    assertEquals(SiteId.EXHENTAI, request.siteId)
                    calls++
                    failure?.let { throw it }
                    return FeedPage(items = emptyList())
                }
            }
        }
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value),
            SiteRegistry(listOf(shared.require(SiteId.EHENTAI), plugin)),
            mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        assertEquals(0, calls)
        assertTrue(vm.uiState.value.accountSections.isEmpty())
        assertTrue(vm.uiState.value.siteAccessStatus.orEmpty().contains("待验证"))
        vm.verifySiteAccess()
        vm.verifySiteAccess()
        advanceUntilIdle()
        assertEquals(1, calls)
        assertTrue(vm.uiState.value.authState.isAuthenticated)
        assertTrue(vm.uiState.value.siteAccessStatus.orEmpty().contains("未放行"))
        assertTrue(vm.uiState.value.accountSections.isEmpty())
        failure = SiteException.Network("offline")
        vm.verifySiteAccess()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.siteAccessStatus.orEmpty().contains("网络暂不可用"))
        failure = SiteException.AuthRequired("会话已失效")
        vm.verifySiteAccess()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.siteAccessStatus.orEmpty().contains("失效"))
        failure = null
        vm.verifySiteAccess()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.siteAccessStatus.orEmpty().contains("已放行"))
        assertEquals("watched", vm.uiState.value.accountSections.single().id)
        vm.refreshAuthState()
        advanceUntilIdle()
        assertEquals("watched", vm.uiState.value.accountSections.single().id)
        identity = AuthState(isAuthenticated = true, epoch = 8)
        vm.refreshAuthState()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.accountSections.isEmpty())
        identity = AuthState(isAuthenticated = false, epoch = 9)
        vm.refreshAuthState()
        advanceUntilIdle()
        vm.verifySiteAccess()
        advanceUntilIdle()
        assertEquals(4, calls)
        assertEquals("未登录共享账号", vm.uiState.value.siteAccessStatus)
    }

    @Test
    fun folderPaginationRetriesFailedPageInPlaceAndKeepsSequence() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        val requestedPages = mutableListOf<Int>()
        var failPage2 = true
        var gatePage2: CompletableDeferred<Unit>? = null
        val plugin = object : SitePlugin by original {
            override val descriptor = original.descriptor.copy(sections = listOf(
                SiteSectionSpec("favorites", "收藏", requiresAuth = true, accountList = SiteAccountList.FAVORITES),
            ))
            override val authProvider = object : AuthProvider by original.authProvider {
                override suspend fun currentAuthState() = AuthState(
                    store.hasSession(id), store.getUsername(id), store.authEpoch(id), sessionExpired = store.sessionExpired(id),
                )
            }
            override val accountFolders = AccountFolders(id, store, "播放列表", MediaKind.VIDEO, { page, _ ->
                requestedPages += page
                if (page == 2) gatePage2?.await()
                if (page == 2 && failPage2) throw SiteException.Network("timeout")
                AccountFolderPage(listOf(AccountFolder("f-$page", "Playlist Page $page")), page, more = page == 1)
            }, { _, _, _ -> error("No private prefetch") })
        }
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()
        assertTrue(requestedPages.isEmpty())

        vm.loadFolders(1)
        advanceUntilIdle()
        assertEquals(listOf(1), requestedPages)
        assertEquals("Playlist Page 1", vm.uiState.value.folderPage?.folders?.single()?.title)

        gatePage2 = CompletableDeferred()
        vm.loadFolders(2)
        runCurrent()
        // Concurrent clicks while page 2 is loading must coalesce.
        vm.loadFolders(2)
        vm.loadFolders(3)
        assertEquals(listOf(1, 2), requestedPages)
        assertEquals(2, vm.uiState.value.folderLoadingPage)

        gatePage2.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.folderPage?.page)
        assertEquals("Playlist Page 1", vm.uiState.value.folderPage?.folders?.single()?.title)
        assertEquals(null, vm.uiState.value.folderLoadingPage)
        assertEquals(2, vm.uiState.value.folderErrorPage)

        failPage2 = false
        gatePage2 = null
        vm.loadFolders(2)
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 2), requestedPages)
        assertEquals(2, vm.uiState.value.folderPage?.page)
        assertEquals("Playlist Page 2", vm.uiState.value.folderPage?.folders?.single()?.title)
        assertEquals(null, vm.uiState.value.folderErrorPage)
    }

    @Test
    fun folderLoadDiscardsLateResponsesOnCollapseIdentityChangeOrRevokedAccess() = runTest {
        val store = InMemorySiteSessionStore()
        val original = createTestSiteRegistry().require(SiteId.IWARA)
        store.saveBearerToken(original.id, "fixture", "A")
        var gate: CompletableDeferred<Unit>? = null
        var nextError: SiteException? = null
        val plugin = object : SitePlugin by original {
            override val descriptor = original.descriptor.copy(sections = listOf(
                SiteSectionSpec("favorites", "收藏", requiresAuth = true, accountList = SiteAccountList.FAVORITES),
            ))
            override val authProvider = object : AuthProvider by original.authProvider {
                override suspend fun currentAuthState() = AuthState(
                    store.hasSession(id), store.getUsername(id), store.authEpoch(id), sessionExpired = store.sessionExpired(id),
                )
            }
            override val accountFolders = AccountFolders(id, store, "播放列表", MediaKind.VIDEO, { page, _ ->
                gate?.await()
                nextError?.let { throw it }
                AccountFolderPage(listOf(AccountFolder("secret-$page", "Secret $page")), page, more = false)
            }, { _, _, _ -> error("No private prefetch") })
        }
        val vm = SiteAccountViewModel(
            RavenRoute.SiteAccount(plugin.id.value), SiteRegistry(listOf(plugin)), mainDispatcherRule.appDispatchers,
        )
        advanceUntilIdle()

        // First-page network error shows retry on page 1
        nextError = SiteException.Network("offline")
        vm.loadFolders(1)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.folderPage)
        assertEquals(1, vm.uiState.value.folderErrorPage)

        // Collapsing while loading discards late response
        nextError = null
        gate = CompletableDeferred()
        vm.loadFolders(1)
        runCurrent()
        vm.loadFolders(0)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.folderPage)
        assertEquals(null, vm.uiState.value.folderErrorPage)

        // Identity switch while loading discards late response
        gate = CompletableDeferred()
        vm.loadFolders(1)
        runCurrent()
        store.saveBearerToken(plugin.id, "second", "B")
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.folderPage)
        assertEquals(null, vm.uiState.value.folderErrorPage)

        // Revoked access clears folders and hides account sections
        vm.refreshAuthState()
        advanceUntilIdle()
        gate = null
        vm.loadFolders(1)
        advanceUntilIdle()
        assertEquals("Secret 1", vm.uiState.value.folderPage?.folders?.single()?.title)
        nextError = SiteException.Forbidden(message = "站点访问已撤销", siteId = plugin.id)
        vm.loadFolders(2)
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.folderPage)
        assertEquals(null, vm.uiState.value.folderErrorPage)
    }
}
