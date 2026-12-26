package com.raven.app.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.raven.app.core.common.RustParsers
import com.raven.app.core.database.NativeSqliteConnection
import com.raven.app.core.database.RustConnectionTransactionRunner
import com.raven.app.core.database.datastore.SettingsDataStore
import com.raven.app.core.database.entity.FavoriteEntity
import com.raven.app.core.database.repository.BackupDaos
import com.raven.app.core.database.repository.BackupDataRepository
import com.raven.app.core.database.repository.PreferencesRepository
import com.raven.app.core.model.FavoriteKind
import com.raven.app.core.model.ReadingSession
import com.raven.app.core.model.SiteId
import com.raven.app.core.network.ApplicationScope
import com.raven.app.core.security.BackupCodec
import com.raven.app.core.security.BackupValidator
import com.raven.app.core.security.InMemoryVaultStorage
import com.raven.app.core.security.VaultCipher
import com.raven.app.core.security.VaultStorage
import com.raven.app.core.security.WebDavConfig
import com.raven.app.core.security.WebDavCredentialStore
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebDavSyncClientTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val baseConfig = WebDavConfig(
        endpointUrl = "https://dav.example.com/vault",
        username = "raven-user",
        password = "app-password",
        backupPassphrase = "test-cloud-backup-passphrase",
        remoteFileName = "backup.rvnbk",
    )

    private suspend fun kotlinx.coroutines.test.TestScope.awaitIdle(
        vm: BackupRestoreViewModel,
        timeoutMs: Long = 5_000L,
        ready: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (System.nanoTime() < deadline) {
            testScheduler.advanceUntilIdle()
            if (!vm.uiState.value.isWebDavBusy && ready()) return
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                java.util.concurrent.locks.LockSupport.parkNanos(10_000_000L)
            }
        }
        testScheduler.advanceUntilIdle()
    }

    private inline fun withHttpsWebDavServer(
        crossinline handler: (RecordedRequest) -> MockResponse,
        block: (WebDavConfig, RavenHttpClient) -> Unit,
    ) {
        val cert = HeldCertificate.Builder()
            .addSubjectAlternativeName("dav.example.com")
            .addSubjectAlternativeName("evil.example")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val server = MockWebServer()
        server.useHttps(serverTls.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = handler(request)
        }
        server.start()
        try {
            val client = RavenHttpClient(
                dns = Dns { listOf(java.net.InetAddress.getLoopbackAddress()) },
                trustManager = clientTls.trustManager,
            )
            val config = baseConfig.copy(endpointUrl = "https://dav.example.com:${server.port}/vault")
            block(config, client)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun nativeConfirmedPullBindsFingerprintAndRollsBackLastTableWithoutReopening() = runTest {
        RustParsers.loadOrThrow()
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        db.favoriteDao.upsert(sampleFavorite("777"))
        val snapshot = db.backupDataRepository.exportPayload().copy(
            readingSessions = (1L..302L).map { ReadingSession(SiteId.R34V, "item", "COMIC", "书", it, 500, 1) },
        )
        val wire = codec.encode(snapshot, baseConfig.backupPassphrase.toCharArray())
        withHttpsWebDavServer(handler = { bytesMockResponse(wire).setHeader("ETag", "\"v1\"") }) { config, http ->
            NativeSqliteConnection.openInMemory().use { connection ->
                connection.bootstrapSchema()
                val runner = RustConnectionTransactionRunner(connection, dispatchers = mainDispatcherRule.appDispatchers)
                val repo = BackupDataRepository(BackupDaos(), db.settingsDataStore, runner)
                val client = WebDavSyncClient(
                    http, repo, codec, validator, db.preferencesRepository, testAppInfo, mainDispatcherRule.appDispatchers,
                )
                val preview = client.pullPreview(config) as WebDavSyncOutcome.PullPreviewReady
                preview.use {
                    assertTrue(checkNotNull(it.decoded.source).metadata.readingSessions.isEmpty())
                    assertEquals(webDavContentFingerprint(snapshot), it.revision.localFingerprint)
                    assertTrue(repo.exportPayload().favorites.isEmpty())
                    connection.execute("CREATE TEMP TRIGGER reject_session BEFORE INSERT ON reading_sessions " +
                        "BEGIN SELECT RAISE(ABORT, 'fixture failure'); END")
                    assertTrue(client.applyConfirmedPull(it) is WebDavSyncOutcome.Error)
                    assertTrue(repo.exportPayload().favorites.isEmpty())
                    assertFalse(repo.recoverPendingSettings())
                    connection.execute("DROP TRIGGER reject_session")
                    repeat(2) { _ ->
                        assertTrue(client.applyConfirmedPull(it) is WebDavSyncOutcome.PullCompleted)
                        val restored = repo.exportPayload()
                        assertEquals(snapshot.favorites, restored.favorites)
                        assertEquals(snapshot.readingSessions.reversed(), restored.readingSessions)
                    }
                }
                assertTrue(client.applyConfirmedPull(preview) is WebDavSyncOutcome.Error)
            }
        }
    }

    @Test
    fun `DAV multi status checks directory failures and gets strong file revisions when HEAD is unavailable`() = runTest {
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        withHttpsWebDavServer(handler = { request ->
            val path = requireNotNull(request.requestUrl).encodedPath
            when (request.method) {
                "HEAD" -> emptyMockResponse(405)
                "PROPFIND" -> {
                    val status = if (path.endsWith(".rvnbk")) "200 OK" else "403 Forbidden"
                    xmlMockResponse(207, "Multi-Status").setBody(
                        """<multistatus xmlns="DAV:"><response><href>$path</href>
                           <propstat><prop><getetag>&quot;v1&quot;</getetag></prop>
                           <status>HTTP/1.1 $status</status></propstat></response></multistatus>""",
                    )
                }
                else -> emptyMockResponse(500)
            }
        }) { config, http ->
            val client = newClient(FakeDatabaseBundle(), codec, validator, http)
            val result = client.testConnection(config)
            assertTrue(result is WebDavSyncOutcome.Error && result.message.contains("403"))
            assertEquals("\"v1\"", client.readRemoteRevision(config.copy(remoteFileName = "file.rvnbk")).etag)
        }
    }

    @Test
    fun `rejects non-HTTPS WebDAV endpoints before sending credentials`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        var called = false
        val client = RavenHttpClient(
            dns = Dns {
                called = true
                throw java.io.IOException("unexpected request")
            },
        )
        val webDav = WebDavSyncClient(
            apiClient = client,
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            preferencesRepository = db.preferencesRepository,
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
        )

        val outcome = webDav.pushBackup(
            WebDavConfig(
                endpointUrl = "http://dav.example.com/raven",
                username = "alice",
                password = "secret",
                backupPassphrase = "Passphrase#1",
            ),
        )
        assertTrue(outcome is WebDavSyncOutcome.Error)
        assertFalse(called)
    }

    @Test
    fun `encrypted RVNBK02 round trip previews before merging and never sends site cookies`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val storage = HashMap<String, ByteArray>()
        var authHeaderSeen: String? = null
        val seenCookies = mutableListOf<String?>()

        db.favoriteDao.upsert(sampleFavorite("777"))

        withHttpsWebDavServer(
            handler = { req ->
                authHeaderSeen = req.getHeader("Authorization")
                seenCookies += req.getHeader("Cookie")
                val path = req.requestUrl!!.encodedPath
                when (req.method) {
                    "PROPFIND" -> xmlMockResponse(207, "Multi-Status")
                    "HEAD" -> emptyMockResponse(if (path in storage) 200 else 404)
                    "PUT" -> {
                        storage[path] = req.body.readByteArray()
                        emptyMockResponse(201)
                    }
                    "GET" -> {
                        val payload = storage[path] ?: return@withHttpsWebDavServer emptyMockResponse(404)
                        bytesMockResponse(payload)
                    }
                    else -> error("Unexpected method ${req.method}")
                }
            },
        ) { config, fakeWebDavHttp ->
            val webDav = WebDavSyncClient(
                apiClient = fakeWebDavHttp,
                backupDataRepository = db.backupDataRepository,
                backupCodec = codec,
                backupValidator = validator,
                preferencesRepository = db.preferencesRepository,
                appInfo = testAppInfo,
                dispatchers = mainDispatcherRule.appDispatchers,
                clockMs = { 55_000L },
            )

            val conn = webDav.testConnection(config)
            assertTrue(conn is WebDavSyncOutcome.Connected)
            assertNotNull(authHeaderSeen)
            assertTrue(authHeaderSeen!!.startsWith("Basic "))

            val push = webDav.pushBackup(config)
            assertTrue(push is WebDavSyncOutcome.PushCompleted)
            push as WebDavSyncOutcome.PushCompleted
            assertTrue(push.syncTimestampSaved)
            assertNull(push.timestampWarning)
            assertNotNull(storage["/vault/backup.rvnbk"])
            assertEquals(55_000L, db.preferencesRepository.currentSettings().webDavLastSyncAt)

            // Wipe local Room favorites; a preview must not repopulate them.
            db.favoriteDao.deleteAll()
            assertEquals(0, db.favoriteDao.getAll().size)

            val preview = webDav.pullPreview(config)
            assertTrue(preview is WebDavSyncOutcome.PullPreviewReady)
            preview as WebDavSyncOutcome.PullPreviewReady
            assertEquals("backup.rvnbk", preview.remoteFileName)
            assertEquals(1, preview.summary.favoritesCount)
            assertTrue(preview.endpointLabel.startsWith("dav.example.com"))
            assertEquals(0, db.favoriteDao.getAll().size)

            val applied = webDav.applyConfirmedPull(preview)
            assertTrue(applied is WebDavSyncOutcome.PullCompleted)
            applied as WebDavSyncOutcome.PullCompleted
            assertTrue(applied.syncTimestampSaved)
            assertEquals(1, db.favoriteDao.getAll().size)
            assertEquals("777", db.favoriteDao.getAll().single().targetId)
            val restored = db.favoriteDao.getAll()
            val repeated = webDav.applyConfirmedPull(preview)
            assertTrue(repeated is WebDavSyncOutcome.PullCompleted)
            assertEquals(applied.mergedSummary, (repeated as WebDavSyncOutcome.PullCompleted).mergedSummary)
            assertEquals(restored, db.favoriteDao.getAll())

            // Dedicated client must carry NO_COOKIES: nothing may ever leak to a third-party DAV host.
            assertTrue(seenCookies.isNotEmpty())
            assertTrue(seenCookies.all { it == null })
        }
    }

    @Test
    fun `ViewModel pull previews and only merges on confirm, cancel leaves local data untouched`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val storage = HashMap<String, ByteArray>()

        db.favoriteDao.upsert(sampleFavorite("777"))

        withHttpsWebDavServer(
            handler = { req ->
                val path = req.requestUrl!!.encodedPath
                when (req.method) {
                    "HEAD" -> emptyMockResponse(if (path in storage) 200 else 404)
                    "PUT" -> {
                        storage[path] = req.body.readByteArray()
                        emptyMockResponse(201)
                    }
                    "GET" -> bytesMockResponse(storage[path]!!)
                    else -> xmlMockResponse(207, "Multi-Status")
                }
            },
        ) { config, http ->
            val webDav = WebDavSyncClient(
                apiClient = http,
                backupDataRepository = db.backupDataRepository,
                backupCodec = codec,
                backupValidator = validator,
                preferencesRepository = db.preferencesRepository,
                appInfo = testAppInfo,
                dispatchers = mainDispatcherRule.appDispatchers,
                clockMs = { 90_000L },
            )
            assertTrue(webDav.pushBackup(config) is WebDavSyncOutcome.PushCompleted)
            db.favoriteDao.deleteAll()

            val vm = createViewModel(db, codec, validator, webDav)
            vm.updateWebDavEndpointUrl(config.endpointUrl)
            vm.updateWebDavUsername(config.username)
            vm.updateWebDavPassword(config.password)
            vm.updateWebDavPassphrase(config.backupPassphrase)
            vm.updateWebDavRemoteFileName(config.remoteFileName)

            vm.pullAndPreviewWebDavBackup()
            awaitIdle(vm) { vm.uiState.value.webDavPullPreview != null || vm.uiState.value.webDavError != null }

            assertNull(vm.uiState.value.webDavError)
            val preview = vm.uiState.value.webDavPullPreview
            assertNotNull(preview)
            assertEquals(1, preview!!.summary.favoritesCount)
            assertEquals(0, db.favoriteDao.getAll().size)
            assertNull(vm.uiState.value.webDavRestoreCompleted)

            vm.cancelWebDavPullPreview()
            advanceUntilIdle()
            assertNull(vm.uiState.value.webDavPullPreview)
            assertEquals(0, db.favoriteDao.getAll().size)

            vm.pullAndPreviewWebDavBackup()
            awaitIdle(vm) { vm.uiState.value.webDavPullPreview != null || vm.uiState.value.webDavError != null }
            assertNotNull(vm.uiState.value.webDavPullPreview)
            vm.confirmWebDavRestore()
            awaitIdle(vm) { vm.uiState.value.webDavRestoreCompleted != null || vm.uiState.value.webDavError != null }

            assertNull(vm.uiState.value.webDavError)
            assertEquals(1, db.favoriteDao.getAll().size)
            assertEquals("777", db.favoriteDao.getAll().single().targetId)
            assertEquals(1, vm.uiState.value.webDavRestoreCompleted!!.mergedSummary.favoritesCount)
            assertEquals(90_000L, vm.uiState.value.webDavLastSyncAt)
            assertNull(vm.uiState.value.webDavPullPreview)
        }
    }

    @Test
    fun `redirect to a foreign origin is rejected and the PUT body is never forwarded`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val methods = mutableListOf<String?>()
        withHttpsWebDavServer(
            handler = { req ->
                methods += req.method
                MockResponse().setResponseCode(307).setHeader("Location", "https://evil.example/backup.rvnbk")
            },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)
            val outcome = webDav.pushBackup(config)
            assertTrue(outcome is WebDavSyncOutcome.Error)
            assertFalse("PUT must not be issued after foreign redirect", "PUT" in methods)
        }
    }

    @Test
    fun `redirect that downgrades to http is rejected before any body is sent`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val methods = mutableListOf<String?>()
        withHttpsWebDavServer(
            handler = { req ->
                methods += req.method
                MockResponse().setResponseCode(308).setHeader("Location", "http://dav.example.com/vault/backup.rvnbk")
            },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)
            assertTrue(webDav.pushBackup(config) is WebDavSyncOutcome.Error)
            assertFalse("PUT must not be issued after downgrade redirect", "PUT" in methods)
        }
    }

    @Test
    fun `redirect to the same host on a different effective port is rejected`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val methods = mutableListOf<String?>()
        withHttpsWebDavServer(
            handler = { req ->
                methods += req.method
                MockResponse().setResponseCode(308).setHeader("Location", "https://dav.example.com:8443/vault/backup.rvnbk")
            },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)
            assertTrue(webDav.pushBackup(config) is WebDavSyncOutcome.Error)
            assertFalse("PUT must not be issued after port-change redirect", "PUT" in methods)
        }
    }

    @Test
    fun `same-origin redirect preserving the method is followed for upload and download`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)
        val storage = HashMap<String, ByteArray>()

        db.favoriteDao.upsert(sampleFavorite("555"))

        withHttpsWebDavServer(
            handler = { req ->
                val path = req.requestUrl!!.encodedPath
                if (path == "/vault/backup.rvnbk") {
                    return@withHttpsWebDavServer MockResponse()
                        .setResponseCode(307)
                        .setHeader("Location", "/dav-root/backup.rvnbk")
                }
                when (req.method) {
                    "HEAD" -> emptyMockResponse(if (path in storage) 200 else 404)
                    "PUT" -> {
                        storage[path] = req.body.readByteArray()
                        emptyMockResponse(201)
                    }
                    "GET" -> bytesMockResponse(storage[path]!!)
                    else -> xmlMockResponse(207, "Multi-Status")
                }
            },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)
            assertTrue(webDav.pushBackup(config) is WebDavSyncOutcome.PushCompleted)
            assertNull(storage["/vault/backup.rvnbk"])
            assertNotNull(storage["/dav-root/backup.rvnbk"])
            assertTrue(webDav.pullPreview(config) is WebDavSyncOutcome.PullPreviewReady)
        }
    }

    @Test
    fun `endpoint with query string keeps the file name as a path segment and preserves the query`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val recordedPaths = mutableListOf<String>()
        val recordedQueries = mutableListOf<String?>()
        val recordedFragments = mutableListOf<String?>()

        withHttpsWebDavServer(
            handler = { req ->
                recordedPaths += req.requestUrl!!.encodedPath
                recordedQueries += req.requestUrl!!.query
                recordedFragments += req.requestUrl!!.fragment
                when (req.method) {
                    "HEAD" -> emptyMockResponse(404)
                    "PUT" -> emptyMockResponse(201).setHeader("ETag", "\"created\"")
                    else -> error("Unexpected method ${req.method}")
                }
            },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)
            val outcome = webDav.pushBackup(
                config.copy(endpointUrl = "${config.endpointUrl}?token=abc&dir=1#section"),
            )
            assertTrue(outcome is WebDavSyncOutcome.PushCompleted)
            assertEquals(List(2) { "/vault/backup.rvnbk" }, recordedPaths)
            assertEquals(List(2) { "token=abc&dir=1" }, recordedQueries)
            assertEquals(List(2) { null }, recordedFragments)
        }
    }

    @Test
    fun `302 on a PUT is not silently degraded to GET and reports the upload as failed`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val methodsSeen = mutableListOf<String>()
        withHttpsWebDavServer(
            handler = { req ->
                methodsSeen += req.method!!
                if (req.method == "HEAD") return@withHttpsWebDavServer emptyMockResponse(404)
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "/dav-root/backup.rvnbk")
            },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)
            val outcome = webDav.pushBackup(config)

            assertTrue(outcome is WebDavSyncOutcome.Error)
            // The PUT is issued once and never replayed as a GET that would fake a success.
            assertEquals(listOf("HEAD", "PUT"), methodsSeen)
            assertFalse(db.preferencesRepository.currentSettings().webDavLastSyncAt > 0L)
        }
    }

    @Test
    fun `timestamp write failure after a successful upload is a warning, not a failed sync`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val failingPrefs = PreferencesRepository(
            settingsDataStore = SettingsDataStore(FailingUpdateDataStore()),
            playbackPreferencesDao = db.playbackPreferencesDao,
            readerPreferencesDao = db.readerPreferencesDao,
        )

        withHttpsWebDavServer(
            handler = { req -> newFileMockResponse(req) },
        ) { config, client ->
            val webDav = WebDavSyncClient(
                apiClient = client,
                backupDataRepository = db.backupDataRepository,
                backupCodec = codec,
                backupValidator = validator,
                preferencesRepository = failingPrefs,
                appInfo = testAppInfo,
                dispatchers = mainDispatcherRule.appDispatchers,
            )

            val push = webDav.pushBackup(config)
            assertTrue(push is WebDavSyncOutcome.PushCompleted)
            push as WebDavSyncOutcome.PushCompleted
            assertFalse(push.syncTimestampSaved)
            assertNotNull(push.timestampWarning)
            assertTrue(push.timestampWarning!!.contains("云端操作已成功"))
            assertTrue(push.uploadedBytes > 0)
        }
    }

    @Test
    fun `testConnection rejects HTTPS downgrade and cross-host redirect on 405 HEAD probe`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        withHttpsWebDavServer(
            handler = {
                MockResponse().setResponseCode(302).setHeader("Location", "http://dav.example.com/vault/")
            },
        ) { config, downgradeClient ->
            val downgradeWebDav = newClient(db, codec, validator, downgradeClient)
            assertTrue(downgradeWebDav.testConnection(config) is WebDavSyncOutcome.Error)
        }

        withHttpsWebDavServer(
            handler = { req ->
                if (req.method == "PROPFIND") {
                    emptyMockResponse(405)
                } else {
                    MockResponse().setResponseCode(302).setHeader("Location", "https://evil.example/backup.rvnbk")
                }
            },
        ) { config, headRedirectClient ->
            val headRedirectWebDav = newClient(db, codec, validator, headRedirectClient)
            assertTrue(headRedirectWebDav.testConnection(config) is WebDavSyncOutcome.Error)
        }
    }

    @Test
    fun `credential save failure on push keeps upload success and reports not saved`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        withHttpsWebDavServer(
            handler = { req -> newFileMockResponse(req) },
        ) { config, client ->
            val webDav = newClient(db, codec, validator, client)

            val readOnlyStore = WebDavCredentialStore(
                cipher = passthroughCipher(),
                storage = object : VaultStorage {
                    override fun getString(key: String): String? = null
                    override fun putString(key: String, value: String) =
                        throw IllegalStateException("vault read-only")
                    override fun remove(key: String) = throw IllegalStateException("vault read-only")
                    override fun keysWithPrefix(prefix: String): Set<String> = emptySet()
                    override fun clear() = throw IllegalStateException("vault read-only")
                },
            )

            val vm = BackupRestoreViewModel(
                backupDataRepository = db.backupDataRepository,
                backupCodec = codec,
                backupValidator = validator,
                safBridge = InMemoryBackupSafBridge(),
                appInfo = testAppInfo,
                dispatchers = mainDispatcherRule.appDispatchers,
                webDavCredentialStore = readOnlyStore,
                webDavSyncClient = webDav,
                preferencesRepository = db.preferencesRepository,
            )
            vm.updateWebDavEndpointUrl(config.endpointUrl)
            vm.updateWebDavUsername(config.username)
            vm.updateWebDavPassword(config.password)
            vm.updateWebDavPassphrase(config.backupPassphrase)
            vm.updateWebDavRemoteFileName(config.remoteFileName)

            vm.pushWebDavBackup()
            awaitIdle(vm) { vm.uiState.value.webDavStatusMessage != null || vm.uiState.value.webDavError != null }

            assertNull(vm.uiState.value.webDavError)
            assertNotNull(vm.uiState.value.webDavStatusMessage)
            assertFalse(vm.uiState.value.webDavSaved)
            assertTrue(vm.uiState.value.webDavWarnings.any { it.contains("WebDAV 配置") })
        }
    }

    @Test
    fun `credential clear failure reports error and keeps the visible fields`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator = validator, siteRegistry = registry)

        val store = WebDavCredentialStore(
            cipher = passthroughCipher(),
            storage = object : VaultStorage {
                private val map = HashMap<String, String>()
                override fun getString(key: String): String? = map[key]
                override fun putString(key: String, value: String) { map[key] = value }
                override fun remove(key: String) = throw IllegalStateException("clear failed")
                override fun keysWithPrefix(prefix: String): Set<String> = emptySet()
                override fun clear() = throw IllegalStateException("clear failed")
            },
        )
        store.save(baseConfig)

        val vm = BackupRestoreViewModel(
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            safBridge = InMemoryBackupSafBridge(),
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            webDavCredentialStore = store,
            preferencesRepository = db.preferencesRepository,
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavSaved)

        vm.clearWebDavConfig()
        advanceUntilIdle()

        // Clear failed, so the record is still stored: the UI must keep claiming "saved" and
        // surface an error instead of a success message.
        assertTrue(vm.uiState.value.webDavSaved)
        assertNotNull(vm.uiState.value.webDavError)
        assertNull(vm.uiState.value.webDavStatusMessage)
        assertEquals(baseConfig.endpointUrl, vm.uiState.value.webDavEndpointUrl)
        assertTrue(vm.uiState.value.webDavPassword.isNotEmpty())
    }

    @Test
    fun `first manual upload from a new device requires explicit overwrite of an existing backup`() = runTest {
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource()
        val otherDevice = FakeDatabaseBundle()
        otherDevice.favoriteDao.upsert(sampleFavorite("801"))
        assertTrue(newClient(otherDevice, codec, validator, remote.client).pushBackup(remote.config) is WebDavSyncOutcome.PushCompleted)

        val local = FakeDatabaseBundle()
        local.favoriteDao.upsert(sampleFavorite("802"))
        val client = newClient(local, codec, validator, remote.client)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(remote.config)
        val vm = createViewModel(local, codec, validator, client, store)
        advanceUntilIdle()
        vm.pushWebDavBackup()
        awaitIdle(vm) { vm.uiState.value.webDavAutoSyncConflict || vm.uiState.value.webDavError != null }
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)
        assertEquals(listOf("*"), remote.preconditions)
        val preview = client.pullPreview(remote.config) as WebDavSyncOutcome.PullPreviewReady
        assertEquals(listOf("801"), preview.decoded.payload.favorites.map { it.targetId })

        vm.updateWebDavRemoteFileName("another.rvnbk")
        vm.forceOverwriteWebDavBackup()
        awaitIdle(vm) { vm.uiState.value.webDavError != null }
        assertNotNull(vm.uiState.value.webDavError)
        assertEquals(listOf("*"), remote.preconditions)
        vm.updateWebDavRemoteFileName(remote.config.remoteFileName)
        vm.forceOverwriteWebDavBackup()
        awaitIdle(vm) { !vm.uiState.value.webDavAutoSyncConflict && vm.uiState.value.webDavError == null }
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        assertEquals(listOf("*", "\"revision-1\""), remote.preconditions)
        val overwritten = client.pullPreview(remote.config) as WebDavSyncOutcome.PullPreviewReady
        assertEquals(listOf("802"), overwritten.decoded.payload.favorites.map { it.targetId })
    }

    @Test
    fun `manual creation and replacement use preconditions even when automatic sync is off`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource().apply { putStatus = 412 }
        val client = newClient(db, codec, validator, remote.client)

        assertTrue(client.pushBackup(remote.config) is WebDavSyncOutcome.Error)
        assertEquals(listOf("*"), remote.preconditions)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        remote.putStatus = null
        assertTrue(client.pushBackup(remote.config) is WebDavSyncOutcome.PushCompleted)
        val acknowledged = remote.etag

        remote.putStatus = 412
        assertTrue(client.pushBackup(remote.config) is WebDavSyncOutcome.Error)
        assertEquals(listOf("*", "*", acknowledged), remote.preconditions)
    }

    @Test
    fun `quiet tag subscription checks do not upload an otherwise identical backup`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource()
        val client = newClient(db, codec, validator, remote.client)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        store.save(remote.config.copy(autoSyncEnabled = true))
        val tag = com.raven.app.core.database.entity.TagSubscriptionEntity(
            siteId = SiteId.R34V.value,
            slug = "tag",
            label = "Tag",
            url = "",
            scope = com.raven.app.core.model.SearchScope.TAG,
            sortOrder = 0,
            createdAt = 1L,
            lastCheckedAt = 10L,
        )
        db.tagSubscriptionDao.upsert(tag)
        client.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)
        db.tagSubscriptionDao.upsert(tag.copy(lastCheckedAt = 20L, nextCheckAfterMs = 100L))
        client.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)

        val acknowledged = db.preferencesRepository.currentSettings().webDavAutoSync
        db.preferencesRepository.sync.setWebDavAutoSyncState(acknowledged.copy(localFingerprint = "a".repeat(64)))
        client.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)
        assertEquals(acknowledged.localFingerprint, db.preferencesRepository.currentSettings().webDavAutoSync.localFingerprint)

        db.tagSubscriptionDao.upsert(tag.copy(label = "Renamed"))
        client.runAutoSync(store)
        assertEquals(2, remote.preconditions.size)
    }

    @Test
    fun `oversized stored queries do not block validation and encryption during upload`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val remote = TestDavResource()
        val client = newClient(db, codec, validator, remote.client)
        val boundary = "a".repeat(2_048)
        for ((index, query) in listOf(boundary, boundary + "b").withIndex()) {
            db.searchHistoryDao.upsert(com.raven.app.core.database.entity.SearchHistoryEntity(
                SiteId.R34V.value, query, com.raven.app.core.model.SearchScope.ALL, searchedAt = index + 1L,
            ))
        }

        assertTrue(client.pushBackup(remote.config) is WebDavSyncOutcome.PushCompleted)
        val preview = client.pullPreview(remote.config) as WebDavSyncOutcome.PullPreviewReady
        assertEquals(listOf(boundary), preview.decoded.payload.searchHistory.map { it.query })
        assertEquals(2, db.searchHistoryDao.getAll().size)
    }

    @Test
    fun `auto sync only uploads changes and resumes after the user merges a newer remote copy`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        val remote = TestDavResource()
        val webDav = newClient(db, codec, validator, remote.client)

        webDav.runAutoSync(store)
        store.save(remote.config)
        webDav.runAutoSync(store)
        assertEquals(0, remote.requests)

        store.save(remote.config.copy(autoSyncEnabled = true))
        webDav.runAutoSync(store)
        assertEquals(listOf("*"), remote.preconditions)
        webDav.runAutoSync(store)
        assertEquals(1, remote.preconditions.size)

        val initialEtag = remote.etag
        db.favoriteDao.upsert(sampleFavorite("801"))
        webDav.runAutoSync(store)
        assertEquals(listOf("*", initialEtag), remote.preconditions)

        remote.etag = "\"external\""
        webDav.runAutoSync(store)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        assertEquals(2, remote.preconditions.size)
        assertTrue(webDav.pushBackup(remote.config) is WebDavSyncOutcome.Error)
        assertEquals(2, remote.preconditions.size)
        val preview = webDav.pullPreview(remote.config) as WebDavSyncOutcome.PullPreviewReady
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        assertTrue(webDav.applyConfirmedPull(preview) is WebDavSyncOutcome.PullCompleted)
        assertFalse(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)

        db.favoriteDao.upsert(sampleFavorite("802"))
        webDav.runAutoSync(store)
        assertEquals("\"external\"", remote.preconditions.last())
        assertEquals(3, remote.preconditions.size)
    }

    @Test
    fun `auto sync backs off after failure then reports a concurrent remote revision as conflict`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        val remote = TestDavResource()
        store.save(remote.config.copy(autoSyncEnabled = true))
        var now = 1_730_000_000_000L
        val webDav = newClient(db, codec, validator, remote.client, clockMs = { now })
        remote.headStatus = 503

        webDav.runAutoSync(store)
        val failed = db.preferencesRepository.currentSettings().webDavAutoSync
        assertEquals(1, failed.failureCount)
        assertTrue(failed.retryAfter > now)
        webDav.runAutoSync(store)
        assertEquals(1, remote.requests)

        now = failed.retryAfter
        remote.headStatus = null
        remote.putStatus = 412
        webDav.runAutoSync(store)
        assertEquals(listOf("*"), remote.preconditions)
        val conflict = db.preferencesRepository.currentSettings().webDavAutoSync
        assertTrue(conflict.hasConflict)
        assertEquals(0, conflict.failureCount)
        assertEquals(0L, db.preferencesRepository.currentSettings().webDavLastSyncAt)
    }

    @Test
    fun `WebDAV conflict stays visible even when autoSync toggle is off and supports smart merge and force overwrite`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        val remote = TestDavResource()
        store.save(remote.config.copy(autoSyncEnabled = true))
        val webDav = newClient(db, codec, validator, remote.client, clockMs = { 1_750_000_000_000L })

        // Seed remote backup then simulate concurrent external modification
        db.favoriteDao.upsert(sampleFavorite("901"))
        webDav.runAutoSync(store)
        remote.etag = "\"remote-v2\""
        db.favoriteDao.upsert(sampleFavorite("902"))
        webDav.runAutoSync(store)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)

        val vm = BackupRestoreViewModel(
            backupDataRepository = db.backupDataRepository,
            backupCodec = codec,
            backupValidator = validator,
            safBridge = InMemoryBackupSafBridge(),
            appInfo = testAppInfo,
            dispatchers = mainDispatcherRule.appDispatchers,
            webDavCredentialStore = store,
            webDavSyncClient = webDav,
            preferencesRepository = db.preferencesRepository,
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)
        assertFalse(vm.uiState.value.webDavHasUnsavedChanges)

        // Turning off auto-sync on saved config persists immediately and MUST NOT hide conflict state
        vm.updateWebDavAutoSyncEnabled(false)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.webDavAutoSyncEnabled)
        assertFalse(vm.uiState.value.webDavHasUnsavedChanges)
        assertFalse(store.load()!!.autoSyncEnabled)
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)

        // Editing endpoint marks unsaved draft changes
        vm.updateWebDavEndpointUrl("https://dav.example.com/vault2")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavHasUnsavedChanges)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        vm.updateWebDavEndpointUrl(remote.config.endpointUrl)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)
        assertFalse(vm.uiState.value.webDavHasUnsavedChanges)

        // Smart merge resolves conflict and keeps both local & remote items
        vm.smartMergeWebDavConflict()
        awaitIdle(vm) { !vm.uiState.value.webDavAutoSyncConflict || vm.uiState.value.webDavError != null }
        assertNull(vm.uiState.value.webDavError)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        assertFalse(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)

        // Simulate another remote conflict and verify forceOverwrite resolves it
        remote.etag = "\"remote-v3\""
        vm.pushWebDavBackup()
        awaitIdle(vm) { vm.uiState.value.webDavError != null }
        assertNotNull(vm.uiState.value.webDavError)
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)

        vm.forceOverwriteWebDavBackup()
        awaitIdle(vm) { !vm.uiState.value.webDavAutoSyncConflict || vm.uiState.value.webDavError != null }
        assertNull(vm.uiState.value.webDavError)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
    }

    @Test
    fun `leaving the page while the sync lock is held still persists disabling auto upload`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        val remote = TestDavResource()
        store.save(remote.config.copy(autoSyncEnabled = true))
        val application = ApplicationScope(mainDispatcherRule.appDispatchers)
        val page = CoroutineScope(mainDispatcherRule.dispatcher)
        try {
            val webDav = newClient(db, codec, validator, remote.client, autoSyncScope = application)
            val state = kotlinx.coroutines.flow.MutableStateFlow(BackupRestoreUiState())
            val config = WebDavBackupConfigController(
                page, state, mainDispatcherRule.appDispatchers, store, webDav, db.preferencesRepository, {},
            )
            config.load()
            advanceUntilIdle()
            assertTrue(state.value.webDavAutoSyncEnabled)

            val unlock = CompletableDeferred<Unit>()
            val hold = launch { webDav.withSyncLock { unlock.await() } }
            runCurrent()
            config.updateAutoSyncEnabled(false)
            runCurrent()
            assertTrue(state.value.isWebDavBusy)
            assertTrue(state.value.webDavAutoSyncEnabled)
            assertTrue(checkNotNull(store.load()).autoSyncEnabled)
            page.cancel()
            unlock.complete(Unit)
            hold.join()

            webDav.runAutoSync(store)
            assertFalse(checkNotNull(store.load()).autoSyncEnabled)
            assertEquals(0, remote.requests)
        } finally {
            page.cancel()
            application.cancel()
        }
    }

    @Test
    fun `successful conditional PUT without a verifiable ETag keeps the persisted conflict visible`() = runTest {
        val db = FakeDatabaseBundle()
        val registry = createTestSiteRegistry()
        val validator = BackupValidator(registry)
        val codec = BackupCodec(validator, registry)
        val store = WebDavCredentialStore(passthroughCipher(), InMemoryVaultStorage())
        val remote = TestDavResource().apply { includeRevision = false }
        store.save(remote.config.copy(autoSyncEnabled = true))
        val client = newClient(db, codec, validator, remote.client)
        val vm = createViewModel(db, codec, validator, client, store)
        advanceUntilIdle()
        vm.pushWebDavBackup()
        awaitIdle(vm) { vm.uiState.value.webDavStatusMessage != null || vm.uiState.value.webDavError != null }
        assertNull(vm.uiState.value.webDavError)
        assertNotNull(vm.uiState.value.webDavStatusMessage)
        assertTrue(db.preferencesRepository.currentSettings().webDavAutoSync.hasConflict)
        assertTrue(vm.uiState.value.webDavAutoSyncConflict)

        vm.forceOverwriteWebDavBackup()
        awaitIdle(vm) { !vm.uiState.value.webDavAutoSyncConflict || vm.uiState.value.webDavError != null }
        assertNull(vm.uiState.value.webDavError)
        assertFalse(vm.uiState.value.webDavAutoSyncConflict)
        assertEquals(listOf("*", null), remote.preconditions)
    }

    private inner class TestDavResource {
        private var bytes: ByteArray? = null
        var etag: String? = null
        var headStatus: Int? = null
        var putStatus: Int? = null
        var includeRevision = true
        var requests = 0
            private set
        val preconditions = mutableListOf<String?>()

        val client: RavenHttpClient
        private val server: MockWebServer = MockWebServer()

        init {
            val cert = HeldCertificate.Builder()
                .addSubjectAlternativeName("dav.example.com")
                .build()
            val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
            val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
            server.useHttps(serverTls.sslSocketFactory(), false)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    requests++
                    return when (request.method) {
                        "HEAD" -> {
                            val status = headStatus ?: if (bytes == null) 404 else 200
                            emptyMockResponse(status).apply {
                                if (includeRevision) etag?.let { setHeader("ETag", it) }
                            }
                        }
                        "GET" -> bytesMockResponse(requireNotNull(bytes)).apply {
                            if (includeRevision) setHeader("ETag", requireNotNull(etag))
                        }
                        "PUT" -> {
                            val ifNoneMatch = request.getHeader("If-None-Match")
                            val ifMatch = request.getHeader("If-Match")
                            val expected = if (bytes == null) ifNoneMatch else ifMatch
                            preconditions += expected
                            val unconditional = ifNoneMatch == null && ifMatch == null
                            val status = putStatus ?: if (unconditional || expected == (etag ?: "*")) 201 else 412
                            if (status != 201) return emptyMockResponse(status)
                            bytes = request.body.readByteArray()
                            val nextEtag = "\"revision-${preconditions.size}\""
                            etag = nextEtag
                            emptyMockResponse(201).apply {
                                if (includeRevision) setHeader("ETag", nextEtag)
                            }
                        }
                        else -> error("Unexpected method ${request.method}")
                    }
                }
            }
            server.start()
            client = RavenHttpClient(
                dns = Dns { listOf(java.net.InetAddress.getLoopbackAddress()) },
                trustManager = clientTls.trustManager,
            )
        }

        val config: WebDavConfig get() = WebDavConfig(
            endpointUrl = "https://dav.example.com:${server.port}/vault",
            username = "raven-user",
            password = "app-password",
            backupPassphrase = "test-cloud-backup-passphrase",
            remoteFileName = "backup.rvnbk",
        )
    }

    // ---- helpers ---------------------------------------------------------------------------

    private fun newFileMockResponse(request: RecordedRequest): MockResponse = when (request.method) {
        "HEAD" -> emptyMockResponse(404)
        "PUT" -> emptyMockResponse(201).setHeader("ETag", "\"created\"")
        else -> error("Unexpected method ${request.method}")
    }

    private val testAppInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app")

    private fun newClient(
        db: FakeDatabaseBundle,
        codec: BackupCodec,
        validator: BackupValidator,
        http: RavenHttpClient,
        clockMs: () -> Long = System::currentTimeMillis,
        autoSyncScope: CoroutineScope? = null,
    ): WebDavSyncClient = WebDavSyncClient(
        apiClient = http,
        backupDataRepository = db.backupDataRepository,
        backupCodec = codec,
        backupValidator = validator,
        preferencesRepository = db.preferencesRepository,
        appInfo = testAppInfo,
        dispatchers = mainDispatcherRule.appDispatchers,
        clockMs = clockMs,
        autoSyncScope = autoSyncScope,
    )

    private fun createViewModel(
        db: FakeDatabaseBundle,
        codec: BackupCodec,
        validator: BackupValidator,
        client: WebDavSyncClient,
        store: WebDavCredentialStore? = null,
    ): BackupRestoreViewModel = BackupRestoreViewModel(
        backupDataRepository = db.backupDataRepository,
        backupCodec = codec,
        backupValidator = validator,
        safBridge = InMemoryBackupSafBridge(),
        appInfo = testAppInfo,
        dispatchers = mainDispatcherRule.appDispatchers,
        webDavSyncClient = client,
        webDavCredentialStore = store,
        preferencesRepository = db.preferencesRepository,
    )

    private fun sampleFavorite(targetId: String) = FavoriteEntity(
        siteId = SiteId.R34V.value,
        kind = FavoriteKind.VIDEO,
        targetId = targetId,
        title = "Cloud Synced Clip",
        url = "https://rule34video.com/video/$targetId/",
        coverUrl = "https://rule34video.com/cover.jpg",
        addedAt = 1_000L,
        extra = emptyMap(),
    )

    private fun passthroughCipher() = object : VaultCipher {
        override fun encrypt(plaintext: ByteArray, associatedData: ByteArray) = plaintext.copyOf()
        override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray) = ciphertext.copyOf()
    }

    private fun emptyMockResponse(code: Int): MockResponse = MockResponse().setResponseCode(code)

    private fun xmlMockResponse(code: Int, message: String): MockResponse = MockResponse()
        .setStatus("HTTP/1.1 $code $message")
        .setHeader("Content-Type", "application/xml")
        .setBody("<multistatus/>")

    private fun bytesMockResponse(payload: ByteArray): MockResponse = MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/octet-stream")
        .setBody(Buffer().write(payload))

    /** DataStore whose every write fails, to exercise post-success timestamp failures. */
    private class FailingUpdateDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flowOf(emptyPreferences())

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = throw IllegalStateException("prefs write failed")
    }
}
