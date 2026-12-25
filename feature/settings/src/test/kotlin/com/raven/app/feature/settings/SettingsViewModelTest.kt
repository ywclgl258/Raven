package com.raven.app.feature.settings

import app.cash.turbine.test
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.model.AppSettings
import com.raven.app.core.media.reader.GalleryPageOptions
import com.raven.app.core.media.reader.GalleryPageRepository
import com.raven.app.core.media.storage.LocalLibraryImporter
import com.raven.app.core.media.storage.StorageRootManager
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.HostPacer
import com.raven.app.core.network.Ipv4FirstDns
import com.raven.app.core.network.MediaRedirectCache
import com.raven.app.core.network.NetworkDiagnostics
import com.raven.app.core.network.NetworkMonitor
import com.raven.app.core.network.PeerTracker
import com.raven.app.core.network.RateLimitLog
import com.raven.app.core.network.RavenOkHttpPool
import com.raven.app.core.network.SiteCookieJar
import com.raven.app.core.network.SiteHttpClient
import com.raven.app.core.network.SystemProxySelector
import com.raven.app.core.security.PrivacyLockStore
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.security.VaultStorage
import com.raven.app.core.sitespi.InMemorySiteSessionStore
import java.io.File
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import com.raven.app.core.network.RavenHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `first resume skips duplicate overview and pending feedback survives collector gaps`() = runTest {
        val registry = createTestSiteRegistry()
        val (vm, _) = buildFixture(registry = registry)
        val provider = registry.get(SiteId.R34V)?.authProvider as FakeSiteAuthProvider
        advanceUntilIdle()
        assertEquals(1, provider.authReads)
        vm.onScreenResumed()
        advanceUntilIdle()
        assertEquals(1, provider.authReads)
        vm.onScreenResumed()
        advanceUntilIdle()
        assertEquals(2, provider.authReads)

        vm.resetAllFeatureTutorials()
        vm.resetAllFeatureTutorials()
        advanceUntilIdle()
        val first = checkNotNull(vm.feedbackEvents.first())
        vm.feedbackEvents.test {
            assertEquals(first, awaitItem())
            vm.acknowledgeFeedback(first.id)
            val second = checkNotNull(awaitItem())
            assertEquals(first.message, second.message)
            assertTrue(first.id < second.id)
            vm.acknowledgeFeedback(first.id)
            expectNoEvents()
            vm.acknowledgeFeedback(second.id)
            assertNull(awaitItem())
        }
    }

    private fun buildFixture(
        server: MockWebServer? = null,
        isDebug: Boolean = false,
        imageLoader: ImageLoader? = null,
        registry: com.raven.app.core.sitespi.SiteRegistry? = null,
        db: FakeDatabaseBundle = FakeDatabaseBundle(),
    ): Pair<SettingsViewModel, FakeDatabaseBundle> {
        val sessionStore = InMemorySiteSessionStore()
        sessionStore.saveCookies(SiteId.R34V, mapOf("PHPSESSID" to "abc"))
        sessionStore.saveUsername(SiteId.R34V, "raven-user")

        val siteRegistry = registry ?: createTestSiteRegistry(sessionStore = sessionStore)
        val privateDir = tempFolder.newFolder("private-${System.nanoTime()}")
        val sharedDir = tempFolder.newFolder("shared-${System.nanoTime()}")
        val localDir = tempFolder.newFolder("local-${System.nanoTime()}")
        val readingCacheRoot = tempFolder.newFolder("reading-cache-${System.nanoTime()}")
        val updatesDir = tempFolder.newFolder("updates-${System.nanoTime()}")

        // Seed two dummy reading-cache page files for nhentai
        val nhentaiCacheDir = File(readingCacheRoot, "nhentai").apply { mkdirs() }
        File(nhentaiCacheDir, "aaa.image").writeBytes(ByteArray(2048) { 1 })
        File(nhentaiCacheDir, "bbb.image").writeBytes(ByteArray(1024) { 2 })

        val storageRootManager = StorageRootManager(
            context = null,
            settingsDataStore = db.settingsDataStore,
            privateRootOverride = privateDir,
            sharedRootOverride = sharedDir,
            sharedPermissionProvider = { true },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val localImporter = LocalLibraryImporter(
            context = null,
            rootDir = localDir,
            dispatchers = mainDispatcherRule.appDispatchers,
            requireAndroidImageDecoder = false,
        )
        val galleryPageRepo = GalleryPageRepository(
            context = null,
            imageClient = RavenHttpClient(),
            storageRootManager = storageRootManager,
            localLibraryImporter = localImporter,
            siteRegistryProvider = { siteRegistry },
            dispatchers = mainDispatcherRule.appDispatchers,
            options = GalleryPageOptions(
                cacheRootOverride = readingCacheRoot,
                requireAndroidImageDecoder = false,
            ),
        )

        val proxySelector = SystemProxySelector()
        val connectionPool = ConnectionPool(4, 1, TimeUnit.MINUTES)
        val peerTracker = PeerTracker()
        val rateLimitLog = RateLimitLog()
        val networkMonitor = NetworkMonitor(
            context = null,
            proxySelector = proxySelector,
            connectionPool = connectionPool,
        )
        val hostPacer = HostPacer()
        val mediaRedirectCache = MediaRedirectCache(eligible = { false }, rateLimitLog = rateLimitLog)
        val okHttpPool = RavenOkHttpPool(
            cacheDir = null,
            connectionPool = connectionPool,
            dispatcher = Dispatcher(),
            dns = Ipv4FirstDns(),
            proxySelector = proxySelector,
            cookieJar = SiteCookieJar(sessionStore, siteRegistry),
            mediaRedirectCache = mediaRedirectCache,
            peerTracker = peerTracker,
            siteRegistryProvider = { siteRegistry },
            sessionStoreProvider = { sessionStore },
        )
        val siteHttpClient = SiteHttpClient(
            okHttpPool = okHttpPool,
            hostPacer = hostPacer,
            sessionStore = sessionStore,
            networkMonitor = networkMonitor,
            rateLimitLog = rateLimitLog,
            siteRegistryProvider = { siteRegistry },
            dispatchers = mainDispatcherRule.appDispatchers,
        )
        val diagnostics = NetworkDiagnostics(
            httpClient = siteHttpClient,
            networkMonitor = networkMonitor,
            proxySelector = proxySelector,
            peerTracker = peerTracker,
            hostPacer = hostPacer,
            mediaRedirectCache = mediaRedirectCache,
            siteRegistry = siteRegistry,
        )

        val appInfo = RavenAppInfo(
            versionName = "1.0.0",
            versionCode = 1L,
            isDebug = isDebug,
            packageName = "com.raven.app",
        )
        val updater = RavenUpdater(
            appInfo = appInfo,
            metadataClient = okHttpPool.apiClient,
            downloadClient = okHttpPool.imageClient,
            updatesDir = updatesDir,
            signatureVerifier = object : ApkSignatureVerifier {
                override fun verify(apkFile: File, releaseTag: String) = Unit
            },
            stateStore = InMemoryUpdateStateStore(),
            dispatchers = mainDispatcherRule.appDispatchers,
            releasesApiBaseUrlOverride = server?.url("/repos/ywclgl258/raven/releases")?.toString(),
        )
        val lockStorage = object : VaultStorage {
            private val map = HashMap<String, String>()
            override fun getString(key: String): String? = map[key]
            override fun putString(key: String, value: String) { map[key] = value }
            override fun remove(key: String) { map.remove(key) }
            override fun keysWithPrefix(prefix: String): Set<String> = map.keys.filter { it.startsWith(prefix) }.toSet()
            override fun clear() { map.clear() }
        }
        val xorCipher = object : VaultCipher {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray = plaintext.copyOf()
            override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray = ciphertext.copyOf()
        }
        val privacyLockStore = PrivacyLockStore(cipher = xorCipher, storage = lockStorage)
        val appLockCoordinator = AppLockSessionCoordinator(
            privacyLockStore = privacyLockStore,
            dispatchers = mainDispatcherRule.appDispatchers,
            elapsedRealtimeMs = { 1_000L },
        )
        appLockCoordinator.onSettingsLoaded(AppSettings())

        val vm = SettingsViewModel(
            dependencies = SettingsViewModelDependencies(
                preferencesRepository = db.preferencesRepository,
                siteRegistry = siteRegistry,
                galleryPageRepository = galleryPageRepo,
                storageRootManager = storageRootManager,
                networkDiagnostics = diagnostics,
                networkMonitor = networkMonitor,
                ravenUpdater = updater,
                appInfo = appInfo,
                dispatchers = mainDispatcherRule.appDispatchers,
                imageLoader = imageLoader,
                privacyLockStore = privacyLockStore,
                appLockCoordinator = appLockCoordinator,
            ),
        )
        return vm to db
    }

    @Test
    fun `persists appearance playback cache download and update preferences reactively`() = runTest {
        val (vm, db) = buildFixture()

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertEquals(5, initial.authSites.size)
            assertTrue(initial.authSites.first { it.descriptor.id == SiteId.R34V }.authState.isAuthenticated)
            assertFalse(initial.settings.autoFullscreen)
            assertFalse(initial.settings.reduceMotion)
            assertTrue(initial.settings.hapticFeedbackEnabled)
            assertNull(initial.settings.startupDefaultSiteId)
            assertEquals(2, initial.readingCache.totalPages)
            assertEquals(3072L, initial.readingCache.totalBytes)

            vm.setReduceTransparency(true)
            vm.setReduceMotion(true)
            vm.setHapticFeedbackEnabled(false)
            vm.setUiSoundEffectsEnabled(false)
            vm.setTranslateTags(false)
            vm.setAutoFullscreen(true)
            vm.setPreferredQuality("1080p")
            vm.setStartupDefaultSiteId(SiteId.NHENTAI)
            vm.setDefaultPlaybackSpeed(1.62f) // snaps to 1.50x
            vm.setStreamCacheEnabled(true)
            vm.setSeekCacheEnabled(false)
            vm.setDownloadUnmeteredOnly(true)
            vm.setAutoUpdateCheck(false)
            advanceUntilIdle()

            val updated = expectMostRecentItem()
            assertTrue(updated.settings.reduceTransparency)
            assertTrue(updated.settings.reduceMotion)
            assertFalse(updated.settings.hapticFeedbackEnabled)
            assertFalse(updated.settings.uiSoundEffectsEnabled)
            assertFalse(updated.settings.translateTags)
            assertTrue(updated.settings.autoFullscreen)
            assertEquals("1080p", updated.settings.preferredQuality)
            assertEquals(SiteId.NHENTAI, updated.settings.startupDefaultSiteId)
            assertEquals(SiteId.HANIME1, updated.settings.activeSiteId)
            assertEquals(1.5f, updated.settings.defaultPlaybackSpeed, 0.001f)
            assertTrue(updated.settings.streamCacheEnabled)
            assertFalse(updated.settings.seekCacheEnabled)
            assertTrue(updated.settings.downloadUnmeteredOnly)
            assertFalse(updated.settings.autoUpdateCheck)

            // Verify DataStore persistence matches UI state
            val persisted = db.preferencesRepository.currentSettings()
            assertTrue(persisted.reduceMotion)
            assertFalse(persisted.hapticFeedbackEnabled)
            assertTrue(persisted.autoFullscreen)
            assertEquals("1080p", persisted.preferredQuality)
            assertEquals(SiteId.NHENTAI, persisted.startupDefaultSiteId)
            assertEquals(1.5f, persisted.defaultPlaybackSpeed, 0.001f)

            vm.setReduceMotion(false)
            vm.setHapticFeedbackEnabled(true)
            vm.setStartupDefaultSiteId(null)
            advanceUntilIdle()
            val reverted = expectMostRecentItem().settings
            assertFalse(reverted.reduceMotion)
            assertTrue(reverted.hapticFeedbackEnabled)
            assertNull(reverted.startupDefaultSiteId)
            val persistedReverted = db.preferencesRepository.currentSettings()
            assertFalse(persistedReverted.reduceMotion)
            assertTrue(persistedReverted.hapticFeedbackEnabled)
            assertNull(persistedReverted.startupDefaultSiteId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `image cache failure reports feedback and allows a successful retry`() = runTest {
        var bytes = 4096L
        var failClear = true
        var memoryClears = 0
        val disk = DiskCache::class.java.cast(Proxy.newProxyInstance(
            DiskCache::class.java.classLoader,
            arrayOf(DiskCache::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getSize" -> bytes
                "clear" -> {
                    check(!failClear) { "disk unavailable" }
                    bytes = 0L
                    null
                }
                else -> error("Unexpected cache call ${method.name}")
            }
        })
        val memory = MemoryCache::class.java.cast(Proxy.newProxyInstance(
            MemoryCache::class.java.classLoader,
            arrayOf(MemoryCache::class.java),
        ) { _, method, _ ->
            check(method.name == "clear") { "Unexpected memory cache call ${method.name}" }
            memoryClears++
            null
        })
        val loader = ImageLoader::class.java.cast(Proxy.newProxyInstance(
            ImageLoader::class.java.classLoader,
            arrayOf(ImageLoader::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getDiskCache" -> disk
                "getMemoryCache" -> memory
                else -> error("Unexpected image loader call ${method.name}")
            }
        })
        val (vm, _) = buildFixture(imageLoader = loader)
        vm.uiState.test {
            advanceUntilIdle()
            assertEquals(4096L, vm.uiState.value.mediaCache.imageBytes)
            vm.clearImageCache()
            advanceUntilIdle()
            val failed = vm.uiState.value
            assertEquals("部分图片缓存清理失败：disk unavailable", failed.feedbackMessage)
            assertEquals(4096L, failed.mediaCache.imageBytes)
            assertFalse(failed.mediaCache.isClearing)
            assertEquals(1, memoryClears)
            vm.acknowledgeFeedback(checkNotNull(vm.feedbackEvents.first()).id)

            failClear = false
            vm.clearImageCache()
            advanceUntilIdle()
            val retried = vm.uiState.value
            assertEquals("已清理封面与缩略图缓存", retried.feedbackMessage)
            assertEquals(0L, retried.mediaCache.imageBytes)
            assertFalse(retried.mediaCache.isClearing)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `clearAllReadingCaches wipes cached gallery pages and updates summary to zero`() = runTest {
        val (vm, _) = buildFixture()

        vm.uiState.test {
            advanceUntilIdle()
            val before = expectMostRecentItem()
            assertEquals(2, before.readingCache.totalPages)
            assertEquals(3072L, before.readingCache.totalBytes)

            vm.clearAllReadingCaches()
            advanceUntilIdle()

            val after = expectMostRecentItem()
            assertEquals(0, after.readingCache.totalPages)
            assertEquals(0L, after.readingCache.totalBytes)
            assertNotNull(after.feedbackMessage)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `prepareDiagnosticsSnapshot populates proxy and routeEpoch without network traffic`() = runTest {
        val (vm, _) = buildFixture()

        vm.uiState.test {
            advanceUntilIdle()
            vm.prepareDiagnosticsSnapshot(SiteId.NHENTAI)
            advanceUntilIdle()

            val state = expectMostRecentItem()
            val report = state.diagnostics.report
            assertNotNull(report)
            assertEquals(SiteId.NHENTAI, report!!.siteId)
            assertEquals("nhentai.net", report.targetHost)
            assertEquals(0L, report.routeEpoch)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `manual update check surfaces available release from GitHub API`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "id": 9001,
                      "tag_name": "v1.2.0",
                      "name": "Raven 1.2.0",
                      "body": "- Obsidian UI polish",
                      "html_url": "https://github.com/ywclgl258/raven/releases/tag/v1.2.0",
                      "assets": [
                        {
                          "id": 77,
                          "name": "raven-1.2.0-universal-release.apk",
                          "size": 1024,
                          "browser_download_url": "https://example.invalid/raven.apk"
                        }
                      ]
                    }
                    """.trimIndent(),
                ),
        )
        server.start()
        try {
            val (vm, _) = buildFixture(server = server, isDebug = false)
            vm.uiState.test {
                expectMostRecentItem()
                vm.checkForUpdates(manual = true)

                var state = awaitItem()
                while (state.updateState !is UpdateUiState.Available) {
                    state = awaitItem()
                }
                val available = state.updateState
                assertEquals("v1.2.0", available.release.tagName)
                assertEquals("raven-1.2.0-universal-release.apk", available.release.asset.fileName)
                cancelAndIgnoreRemainingEvents()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `privacy PIN guard, incognito, playback and reader settings, and cache clear work`() = runTest {
        val (vm, db) = buildFixture()

        vm.uiState.test {
            advanceUntilIdle()
            val initial = expectMostRecentItem()
            assertFalse(initial.hasAppPin)
            assertFalse(initial.settings.appLockEnabled)

            // Enabling app lock without configuring a PIN must stay false and explain why
            vm.setAppLockEnabled(true)
            advanceUntilIdle()
            val blocked = expectMostRecentItem()
            assertFalse(blocked.settings.appLockEnabled)
            assertNotNull(blocked.feedbackMessage)
            vm.assertAndAcknowledgeFeedback("请先设置 4 到 8 位数字解锁 PIN")

            // Configure valid PIN and verify lock + timeout + incognito + screen secure + reader settings persist
            assertTrue(vm.configureAppPin("2580"))
            vm.setAppLockTimeoutSeconds(60)
            vm.setIncognitoMode(true)
            vm.setPrivacyScreenSecure(true)
            vm.setAutoplayVideo(false)
            vm.setBackgroundAudioPlayback(true)
            vm.setReaderTapZonesEnabled(false)
            vm.setReaderShowStatusBar(true)
            vm.setReaderPrefetchPages(5)
            vm.setReaderMemoryBudgetMb(48)
            vm.setReaderAutoSplitWidePages(true)
            vm.setReaderImageUpscaleScale(2)
            vm.setBackgroundSubscriptionSync(false)
            advanceUntilIdle()

            val updated = expectMostRecentItem()
            assertTrue(updated.hasAppPin)
            assertTrue(updated.settings.appLockEnabled)
            assertEquals(60, updated.settings.appLockTimeoutSeconds)
            assertTrue(updated.settings.incognitoMode)
            assertTrue(updated.settings.privacyScreenSecure)
            assertFalse(updated.settings.autoplayVideo)
            assertTrue(updated.settings.backgroundAudioPlayback)
            assertFalse(updated.settings.readerTapZonesEnabled)
            assertTrue(updated.settings.readerShowStatusBar)
            assertEquals(5, updated.settings.readerPrefetchPages)
            assertEquals(48, updated.settings.readerMemoryBudgetMb)
            assertTrue(updated.settings.readerAutoSplitWidePages)
            assertEquals(2, updated.settings.readerImageUpscaleScale)
            assertFalse(updated.settings.backgroundSubscriptionSync)
            vm.assertAndAcknowledgeFeedback("已设置应用锁 PIN 并开启锁定保护")

            // Clearing without verifying current PIN must be rejected
            vm.clearAppPin()
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().hasAppPin)
            assertTrue(db.preferencesRepository.currentSettings().appLockEnabled)
            vm.assertAndAcknowledgeFeedback("清除应用锁 PIN 前请先验证当前主 PIN 或生物识别")

            // Clearing with valid current PIN succeeds
            vm.clearAppPin(currentPin = "2580")
            advanceUntilIdle()
            val cleared = expectMostRecentItem()
            assertFalse(cleared.hasAppPin)
            assertFalse(cleared.settings.appLockEnabled)
            assertFalse(db.preferencesRepository.currentSettings().appLockEnabled)
            vm.assertAndAcknowledgeFeedback("已关闭并清除应用锁 PIN")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `app lock mutations require current PIN or biometric and decoy PIN enforces distinct rules`() = runTest {
        val (vm, db) = buildFixture()

        vm.uiState.test {
            advanceUntilIdle()
            assertTrue(vm.configureAppPin("2580"))
            advanceUntilIdle()
            assertTrue(expectMostRecentItem().hasAppPin)
            assertTrue(db.preferencesRepository.currentSettings().appLockEnabled)
            vm.assertAndAcknowledgeFeedback("已设置应用锁 PIN 并开启锁定保护")

            // 1. Disabling app lock without current PIN or with wrong PIN is blocked
            var disableOk = true
            vm.setAppLockEnabled(false, currentPin = "0000") { disableOk = it }
            advanceUntilIdle()
            assertFalse(disableOk)
            assertTrue(db.preferencesRepository.currentSettings().appLockEnabled)
            vm.assertAndAcknowledgeFeedback("关闭应用锁前请先验证当前主 PIN 或生物识别")

            // 2. Changing existing PIN without verifying current PIN is blocked
            var changeOk = true
            vm.configureAppPin("1357", currentPin = "0000", onResult = { changeOk = it })
            advanceUntilIdle()
            assertFalse(changeOk)
            vm.assertAndAcknowledgeFeedback("当前主 PIN 校验未通过，无法修改解锁 PIN")

            // 3. Decoy PIN cannot equal main PIN and requires main PIN verification
            var decoySameOk = true
            vm.configureDecoyPin("2580", currentMainPin = "2580") { decoySameOk = it }
            advanceUntilIdle()
            assertFalse(decoySameOk)
            assertFalse(expectMostRecentItem().hasDecoyPin)
            vm.assertAndAcknowledgeFeedback("访客 PIN 不能与主 PIN 相同")

            var decoyWrongMainOk = true
            vm.configureDecoyPin("9999", currentMainPin = "0000") { decoyWrongMainOk = it }
            advanceUntilIdle()
            assertFalse(decoyWrongMainOk)
            assertFalse(expectMostRecentItem().hasDecoyPin)
            vm.assertAndAcknowledgeFeedback("当前主 PIN 校验未通过，无法配置访客 PIN")

            // 4. Valid main PIN authorizes setting distinct decoy PIN
            var decoySetOk = false
            vm.configureDecoyPin("9999", currentMainPin = "2580") { decoySetOk = it }
            advanceUntilIdle()
            assertTrue(decoySetOk)
            assertTrue(expectMostRecentItem().hasDecoyPin)
            vm.assertAndAcknowledgeFeedback("已设置访客/伪装 PIN（不纳入加密备份）")

            // 5. Decoy PIN must NEVER authorize disabling or clearing main PIN
            var decoyClearMainOk = true
            vm.clearAppPin(currentPin = "9999") { decoyClearMainOk = it }
            advanceUntilIdle()
            assertFalse(decoyClearMainOk)
            assertTrue(expectMostRecentItem().hasAppPin)
            vm.assertAndAcknowledgeFeedback("清除应用锁 PIN 前请先验证当前主 PIN 或生物识别")

            // 6. Biometric verification or correct main PIN allows changing PIN and disabling lock
            var bioChangeOk = false
            vm.configureAppPin("6543", biometricVerified = true, onResult = { bioChangeOk = it })
            advanceUntilIdle()
            assertTrue(bioChangeOk)
            vm.assertAndAcknowledgeFeedback("已设置应用锁 PIN 并开启锁定保护")

            var pinDisableOk = false
            vm.setAppLockEnabled(false, currentPin = "6543") { pinDisableOk = it }
            advanceUntilIdle()
            assertTrue(pinDisableOk)
            assertFalse(db.preferencesRepository.currentSettings().appLockEnabled)
            assertTrue(db.preferencesRepository.currentSettings().appLockExplicitlyDisabled)

            // 7. Clearing main PIN with verified PIN clears both main PIN and decoy PIN
            var clearOk = false
            vm.clearAppPin(currentPin = "6543") { clearOk = it }
            advanceUntilIdle()
            assertTrue(clearOk)
            val finalState = expectMostRecentItem()
            assertFalse(finalState.hasAppPin)
            assertFalse(finalState.hasDecoyPin)
            vm.assertAndAcknowledgeFeedback("已关闭并清除应用锁 PIN")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `settings write failure reports feedback and leaves the previous value available for retry`() = runTest {
        val backingStore = InMemoryPreferencesDataStore()
        var writeFailure: Exception? = CancellationException("test write cancelled")
        val dataStore = object : DataStore<Preferences> by backingStore {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                writeFailure?.let { throw it }
                return backingStore.updateData(transform)
            }
        }
        val (vm, db) = buildFixture(db = FakeDatabaseBundle(SettingsDataStore(dataStore)))

        vm.setReduceTransparency(true)
        advanceUntilIdle()
        assertNull(vm.feedbackEvents.first())

        writeFailure = IOException("temporary write failure")

        vm.setReduceTransparency(true)
        advanceUntilIdle()
        assertFalse(db.preferencesRepository.currentSettings().reduceTransparency)
        vm.assertAndAcknowledgeFeedback("设置保存失败，请重试")

        writeFailure = null
        vm.setReduceTransparency(true)
        advanceUntilIdle()
        assertTrue(db.preferencesRepository.currentSettings().reduceTransparency)
    }

    private suspend fun SettingsViewModel.assertAndAcknowledgeFeedback(expected: String) {
        val feedback = checkNotNull(feedbackEvents.first()) { "Expected queued feedback: $expected" }
        assertEquals(expected, feedback.message)
        acknowledgeFeedback(feedback.id)
    }

    @Test
    fun `per-site incognito, safe cover mode, and series retention persist independently`() = runTest {
        val (vm, db) = buildFixture()

        vm.uiState.test {
            advanceUntilIdle()
            vm.setSiteIncognito(SiteId.NHENTAI, true)
            vm.setSafeCoverMode(true)
            vm.setSeriesRetentionMaxChapters(10)
            vm.setAutoDeleteReadChapters(true)
            advanceUntilIdle()

            val state = expectMostRecentItem()
            assertTrue(SiteId.NHENTAI.value in state.settings.incognitoSiteIds)
            assertTrue(state.safeCoverMode)
            assertEquals(10, state.settings.seriesRetentionMaxChapters)
            assertTrue(state.settings.autoDeleteReadChapters)

            val persisted = db.preferencesRepository.currentSettings()
            assertTrue(SiteId.NHENTAI.value in persisted.incognitoSiteIds)
            assertEquals(10, persisted.seriesRetentionMaxChapters)
            assertTrue(persisted.autoDeleteReadChapters)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `AppLockSessionCoordinator unlocks decoy session with enforced safe cover mode`() = runTest {
        val lockStorage = object : VaultStorage {
            private val map = HashMap<String, String>()
            override fun getString(key: String): String? = map[key]
            override fun putString(key: String, value: String) { map[key] = value }
            override fun remove(key: String) { map.remove(key) }
            override fun keysWithPrefix(prefix: String): Set<String> = map.keys.filter { it.startsWith(prefix) }.toSet()
            override fun clear() { map.clear() }
        }
        val cipher = object : VaultCipher {
            override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray = plaintext.copyOf()
            override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray = ciphertext.copyOf()
        }
        val store = PrivacyLockStore(cipher = cipher, storage = lockStorage)
        store.setPin("2580")
        store.setDecoyPin("9999")
        val coordinator = AppLockSessionCoordinator(
            privacyLockStore = store,
            dispatchers = mainDispatcherRule.appDispatchers,
            elapsedRealtimeMs = { 10_000L },
        )
        coordinator.onSettingsLoaded(com.raven.app.core.database.model.AppSettings(appLockEnabled = true))
        assertTrue(coordinator.state.value.isLocked)

        // Decoy PIN unlocks into decoy session with safeCoverMode locked ON
        assertTrue(coordinator.verifyPin("9999", nowElapsedMs = 10_000L))
        assertFalse(coordinator.state.value.isLocked)
        assertTrue(coordinator.state.value.isDecoySession)
        assertTrue(coordinator.state.value.safeCoverMode)
        coordinator.setSafeCoverMode(false)
        assertTrue(coordinator.state.value.safeCoverMode)

        coordinator.onAppBackgrounded(10_000L)
        coordinator.onAppForegrounded(11_000L)
        assertTrue(coordinator.verifyPin("2580", nowElapsedMs = 10_000L))
        assertFalse(coordinator.state.value.isLocked)
        assertFalse(coordinator.state.value.isDecoySession)
    }
}
