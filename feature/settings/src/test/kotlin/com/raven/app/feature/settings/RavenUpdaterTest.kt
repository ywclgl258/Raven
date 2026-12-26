package com.raven.app.feature.settings

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import com.raven.app.core.network.RavenHttpClient
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class RavenUpdaterTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `isRemoteVersionNewer compares semantic versions and prereleases deterministically`() {
        assertTrue(RavenUpdater.isRemoteVersionNewer("v1.0.1", "1.0.0"))
        assertTrue(RavenUpdater.isRemoteVersionNewer("v1.2.0", "1.1.9"))
        assertTrue(RavenUpdater.isRemoteVersionNewer("2.0", "1.9.9"))
        assertTrue(RavenUpdater.isRemoteVersionNewer("1.0.0", "1.0.0-beta.1"))
        assertTrue(RavenUpdater.isRemoteVersionNewer("v1.0.0-rc.2", "1.0.0-rc.1"))

        assertFalse(RavenUpdater.isRemoteVersionNewer("v1.0.0", "1.0.0"))
        assertFalse(RavenUpdater.isRemoteVersionNewer("v0.9.9", "1.0.0"))
        assertFalse(RavenUpdater.isRemoteVersionNewer("1.0.0-beta.1", "1.0.0"))
        assertFalse(RavenUpdater.isRemoteVersionNewer("not-a-version", "1.0.0"))
    }

    @Test
    fun `selectReleaseAsset skips debug APKs honors compatibilityMode and prioritizes device ABI then universal`() {
        val assets = listOf(
            GitHubReleaseAssetDto(1L, "checksums.txt", 256L, "https://example.invalid/checksums.txt"),
            GitHubReleaseAssetDto(2L, "raven-1.2.0-debug.apk", 5000L, "https://example.invalid/debug.apk"),
            GitHubReleaseAssetDto(3L, "raven-1.2.0-armeabi-v7a-release.apk", 8000L, "https://example.invalid/v7a.apk"),
            GitHubReleaseAssetDto(4L, "raven-1.2.0-arm64-v8a-release.apk", 9000L, "https://example.invalid/arm64.apk"),
            GitHubReleaseAssetDto(5L, "raven-1.2.0-universal-release.apk", 12000L, "https://example.invalid/uni.apk"),
            GitHubReleaseAssetDto(6L, "raven-1.2.0-compat-2.0.0.apk", 11000L, "https://example.invalid/compat.apk"),
        )

        // Prefers matching device ABI first
        val arm64 = RavenUpdater.selectReleaseAsset(
            assets = assets,
            compatibilityMode = false,
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        )
        assertEquals("raven-1.2.0-arm64-v8a-release.apk", arm64?.name)

        // Falls back to universal when device ABI is x86_64
        val universal = RavenUpdater.selectReleaseAsset(
            assets = assets,
            compatibilityMode = false,
            supportedAbis = listOf("x86_64"),
        )
        assertEquals("raven-1.2.0-universal-release.apk", universal?.name)

        // Old Android prefers a compatible legacy asset when the release includes one.
        val mirrorAssets = listOf(assets[4])
        assertEquals(assets[4], RavenUpdater.selectReleaseAsset(mirrorAssets, true, listOf("x86_64")))
        val compat = RavenUpdater.selectReleaseAsset(
            assets = assets,
            compatibilityMode = true,
            supportedAbis = listOf("arm64-v8a"),
        )
        assertEquals("raven-1.2.0-compat-2.0.0.apk", compat?.name)

        // Returns null when only mismatched ABI exists
        val only64BitCompat = listOf(assets[5].copy(name = "raven-x86_64-compat.apk"))
        assertNull(RavenUpdater.selectReleaseAsset(only64BitCompat, true, listOf("x86")))
        assertEquals(assets[4], RavenUpdater.selectReleaseAsset(only64BitCompat + assets[4], true, listOf("x86")))
        val onlyArm64 = listOf(assets[3])
        assertNull(
            RavenUpdater.selectReleaseAsset(
                assets = onlyArm64,
                compatibilityMode = false,
                supportedAbis = listOf("x86"),
            ),
        )
    }

    @Test
    fun `debug build skips network calls and 12h auto-check throttle gates non-manual checks`() = runTest {
        val updatesDir = tempFolder.newFolder("updates-throttle")
        var nowMs = 1_730_000_000_000L
        val stateStore = InMemoryUpdateStateStore(PersistedUpdateState(lastCheckedAtMs = nowMs - 1_000L))
        val client = RavenHttpClient()

        // Debug build skips immediately
        val debugUpdater = RavenUpdater(
            appInfo = RavenAppInfo("1.0.0-debug", 1L, isDebug = true, packageName = "com.raven.app.debug"),
            metadataClient = client,
            downloadClient = client,
            updatesDir = updatesDir,
            signatureVerifier = object : ApkSignatureVerifier {
                override fun verify(apkFile: File, releaseTag: String) = Unit
            },
            stateStore = stateStore,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockMs = { nowMs },
        )
        assertFalse(debugUpdater.shouldRunAutoCheck(autoUpdateEnabled = true))
        assertTrue(debugUpdater.checkForUpdate(manual = true) is UpdateCheckOutcome.DebugBuildSkipped)

        // Release build throttled inside 12h window for auto checks
        val releaseUpdater = RavenUpdater(
            appInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app"),
            metadataClient = client,
            downloadClient = client,
            updatesDir = updatesDir,
            signatureVerifier = object : ApkSignatureVerifier {
                override fun verify(apkFile: File, releaseTag: String) = Unit
            },
            stateStore = stateStore,
            dispatchers = mainDispatcherRule.appDispatchers,
            clockMs = { nowMs },
        )
        assertFalse(releaseUpdater.shouldRunAutoCheck(autoUpdateEnabled = true))
        assertEquals(UpdateCheckOutcome.Throttled, releaseUpdater.checkForUpdate(manual = false))

        // After 12h elapses, auto check becomes eligible again
        nowMs += RavenUpdater.AUTO_CHECK_INTERVAL_MS
        assertTrue(releaseUpdater.shouldRunAutoCheck(autoUpdateEnabled = true))
        assertFalse(releaseUpdater.shouldRunAutoCheck(autoUpdateEnabled = false))
    }

    @Test
    fun `downloads streams verifies SHA-256 and signing cert then reuses verified cache`() = runTest {
        val server = MockWebServer()
        val fakeApkBytes = ByteArray(16_384) { idx -> (idx * 17 and 0xFF).toByte() }
        val expectedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(fakeApkBytes)
            .joinToString("") { b -> String.format(Locale.ROOT, "%02x", b) }

        val releaseJson = """
            {
              "id": 500,
              "tag_name": "v1.3.0",
              "name": "Raven 1.3.0",
              "body": "Security & streaming improvements",
              "html_url": "https://github.com/ywclgl258/raven/releases/tag/v1.3.0",
              "assets": [
                {
                  "id": 901,
                  "name": "raven-1.3.0-universal-release.apk",
                  "size": ${fakeApkBytes.size},
                  "browser_download_url": "https://example.invalid/raven.apk",
                  "digest": "sha256:$expectedSha256"
                }
              ]
            }
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(releaseJson))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(fakeApkBytes)))
        server.start()

        try {
            val updatesDir = tempFolder.newFolder("updates-download")
            var checkedAt = 2_000L
            val stateFile = File(updatesDir, "updater-state.json").apply {
                writeText("""{"lastCheckedAtMs":1000,"futureField":true}""")
            }
            val stateStore = FileUpdateStateStore(stateFile, mainDispatcherRule.appDispatchers)
            assertEquals(PersistedUpdateState(lastCheckedAtMs = 1_000L), stateStore.read())
            var verifyCalls = 0
            var freeBytes = fakeApkBytes.size.toLong()
            val client = RavenHttpClient()

            fun newUpdater(metadata: RavenHttpClient, store: FileUpdateStateStore) = RavenUpdater(
                appInfo = RavenAppInfo("1.0.0", 1L, false, "com.raven.app", mirrorReleasesApiBaseUrl = null),
                metadataClient = metadata,
                downloadClient = client,
                updatesDir = updatesDir,
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) {
                        verifyCalls += 1
                    }
                },
                stateStore = store,
                supportedAbisProvider = { listOf("arm64-v8a") },
                dispatchers = mainDispatcherRule.appDispatchers,
                clockMs = { checkedAt },
                releasesApiBaseUrlOverride = server.url("/repos/ywclgl258/raven/releases").toString(),
                usableSpaceBytes = { freeBytes },
            )

            val updater = newUpdater(client, stateStore)
            val checkOutcome = updater.checkForUpdate(manual = true)
            val available = checkOutcome as? UpdateCheckOutcome.UpdateAvailable
            assertNotNull(available)

            val progressEvents = mutableListOf<UpdateDownloadProgress>()
            val verifiedApk = updater.downloadAndVerify(available!!.release) { progressEvents += it }
            assertTrue(verifiedApk.isFile)
            assertEquals("$expectedSha256.apk", verifiedApk.name)
            assertEquals(1, verifyCalls)
            assertEquals(fakeApkBytes.size.toLong(), progressEvents.last().downloadedBytes)
            assertEquals(
                PersistedUpdateState(
                    lastCheckedAtMs = checkedAt,
                    pendingTag = "v1.3.0",
                    pendingReleaseId = 500L,
                    pendingAssetId = 901L,
                    pendingSizeBytes = fakeApkBytes.size.toLong(),
                    pendingSha256 = expectedSha256,
                ),
                FileUpdateStateStore(stateFile, mainDispatcherRule.appDispatchers).read(),
            )

            freeBytes = 0L
            // Revalidate the existing file without another network request or disk-space gate.
            val reused = updater.downloadAndVerify(available.release)
            assertEquals(verifiedApk.canonicalPath, reused.canonicalPath)
            assertEquals(2, verifyCalls)
            assertEquals(2, server.requestCount)

            val pending = stateStore.read()
            checkedAt += 1_000L
            fun reload() = FileUpdateStateStore(stateFile, mainDispatcherRule.appDispatchers)
            val offline = client.copy(dns = Dns { throw IOException("offline") })
            val restarted = newUpdater(offline, reload())
            assertEquals(UpdateCheckOutcome.Throttled, restarted.checkForUpdate(manual = false))
            val failure = restarted.checkForUpdate(manual = true) as UpdateCheckOutcome.Error
            assertTrue(failure.message, failure.message.contains("offline"))
            assertEquals(pending, reload().read())

            server.enqueue(MockResponse().setBody(releaseJson))
            val recovered = newUpdater(client, reload()).checkForUpdate(manual = true) as UpdateCheckOutcome.UpdateAvailable
            assertEquals(verifiedApk, recovered.release.cachedApk)
            assertEquals(pending.copy(lastCheckedAtMs = checkedAt), reload().read())
            assertEquals(3, verifyCalls)
            assertEquals(3, server.requestCount)

            for (tag in listOf("v1.0.0", "v0.9.9")) {
                server.enqueue(MockResponse().setBody(releaseJson.replace("v1.3.0", tag)))
                val result = newUpdater(client, reload()).checkForUpdate(manual = true)
                assertEquals(UpdateCheckOutcome.UpToDate("1.0.0", tag), result)
                assertFalse(verifiedApk.exists())
            }
            assertEquals(3, verifyCalls)
            assertEquals(5, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `failed direct GitHub APK download uses the matching verified VPS asset`() = runTest {
        MockWebServer().use { server ->
            val apk = "signed apk fixture"
            val hash = okio.ByteString.of(*apk.encodeToByteArray()).sha256().hex()
            val releasePath = "/ywclgl258/Raven/releases/download/v1.3.0/raven-release.apk"
            fun metadata(id: Long) = """{"id":$id,"tag_name":"v1.3.0","assets":[
                {"id":$id,"name":"raven-release.apk","size":${apk.length},
                "browser_download_url":"https://github.com$releasePath","digest":"sha256:$hash"}]}"""
            val mirrorBase = server.url("/vps").toString()
            server.enqueue(MockResponse().setBody(metadata(1)))
            server.enqueue(MockResponse().setBody(metadata(2)))
            server.enqueue(MockResponse().setBody(apk))
            var attemptedGithub = false
            val client = RavenHttpClient(
                dns = Dns { host ->
                    if (host == "github.com") {
                        attemptedGithub = true
                        throw java.net.UnknownHostException("offline fixture")
                    }
                    Dns.SYSTEM.lookup(host)
                },
            )
            var verified = 0
            val state = InMemoryUpdateStateStore()
            val updater = RavenUpdater(
                appInfo = RavenAppInfo("1.0.0", 1L, false, "com.raven.app", mirrorReleasesApiBaseUrl = mirrorBase),
                metadataClient = client,
                downloadClient = client,
                updatesDir = tempFolder.newFolder("apk-source-fallback"),
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) { verified++ }
                },
                stateStore = state,
                supportedAbisProvider = { emptyList() },
                dispatchers = mainDispatcherRule.appDispatchers,
                releasesApiBaseUrlOverride = server.url("/github").toString(),
                usableSpaceBytes = { it.usableSpace },
            )
            val release = (updater.checkForUpdate(manual = true) as UpdateCheckOutcome.UpdateAvailable).release
            assertEquals(apk, updater.downloadAndVerify(release).readText())
            assertTrue(attemptedGithub)
            assertEquals(1, verified)
            assertEquals(2L, state.read().pendingAssetId)
            assertEquals(3, server.requestCount)
            assertEquals(
                listOf("/github/latest", "/vps/latest", "/vps/assets/2"),
                List(3) { server.takeRequest().path },
            )
        }
    }

    @Test
    fun `GitHub rate limit falls back to VPS metadata and keeps APK download on VPS`() = runTest {
        val server = MockWebServer()
        val fakeApkBytes = ByteArray(4_096) { idx -> (idx * 31 and 0xFF).toByte() }
        val expectedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(fakeApkBytes)
            .joinToString("") { b -> String.format(Locale.ROOT, "%02x", b) }
        server.start()
        val mirrorBase = server.url("/raven/releases").toString().trimEnd('/')
        val releaseJson = """
            {
              "id": 9000013,
              "tag_name": "v1.3.0",
              "name": "Raven 1.3.0",
              "body": "VPS mirror",
              "html_url": "$mirrorBase/latest",
              "assets": [{
                "id": 9000013,
                "name": "raven-1.3.0-universal-release.apk",
                "size": ${fakeApkBytes.size},
                "browser_download_url": "$mirrorBase/assets/9000013",
                "digest": "sha256:$expectedSha256"
              }]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(429).setBody("rate limit"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(releaseJson))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(fakeApkBytes)))

        try {
            val updater = RavenUpdater(
                appInfo = RavenAppInfo(
                    versionName = "1.0.0",
                    versionCode = 1L,
                    isDebug = false,
                    packageName = "com.raven.app",
                    mirrorReleasesApiBaseUrl = mirrorBase,
                ),
                metadataClient = RavenHttpClient(),
                downloadClient = RavenHttpClient(),
                updatesDir = tempFolder.newFolder("updates-vps-fallback"),
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) = Unit
                },
                stateStore = InMemoryUpdateStateStore(),
                supportedAbisProvider = { listOf("arm64-v8a") },
                dispatchers = mainDispatcherRule.appDispatchers,
                releasesApiBaseUrlOverride = server.url("/github/releases").toString(),
                usableSpaceBytes = { it.usableSpace },
            )

            val available = updater.checkForUpdate(manual = true) as UpdateCheckOutcome.UpdateAvailable
            assertEquals(mirrorBase, available.release.sourceBaseUrl)
            val verified = updater.downloadAndVerify(available.release)
            assertTrue(verified.isFile)
            assertEquals("/github/releases/latest", server.takeRequest().path)
            assertEquals("/raven/releases/latest", server.takeRequest().path)
            assertEquals("/raven/releases/assets/9000013", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `disk tamper after certificate check cannot replace an existing APK`() = runTest {
        MockWebServer().use { server ->
            val bytes = "verified".encodeToByteArray()
            val hash = updateDigestHex(MessageDigest.getInstance("SHA-256").digest(bytes))
            val root = tempFolder.newFolder("publish")
            val release = releaseWithSize(bytes.size.toLong())
            val dir = release.asset.cacheDirectory(root).apply { mkdirs() }
            val prior = File(dir, "$hash.apk").apply { writeBytes(bytes) }
            val files = UpdateApkFiles(RavenHttpClient(), "1", root, object : ApkSignatureVerifier {
                override fun verify(apkFile: File, releaseTag: String) {
                    apkFile.writeBytes(ByteArray(bytes.size))
                }
            }) { Long.MAX_VALUE }
            server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
            val failure = runCatching { files.downloadVerified(release, server.url("/download").toString()) {} }
            assertTrue(failure.exceptionOrNull() is UpdateVerificationException)
            assertEquals(listOf(prior), dir.listFiles().orEmpty().toList())
            assertTrue(prior.readBytes().contentEquals(bytes))
        }
    }

    @Test
    fun `rejects tampered APK signature or digest and cleans temporary file`() = runTest {
        val server = MockWebServer()
        val fakeApkBytes = ByteArray(2048) { 9 }
        val wrongSha256 = "0".repeat(64)

        val release = RavenReleaseInfo(
            releaseId = 600L,
            tagName = "v1.4.0",
            title = "Raven 1.4.0",
            releaseNotes = "",
            htmlUrl = "",
            asset = RavenReleaseAsset(
                releaseId = 600L,
                assetId = 902L,
                fileName = "raven-1.4.0-universal-release.apk",
                sizeBytes = fakeApkBytes.size.toLong(),
                downloadUrl = "",
                expectedSha256 = wrongSha256,
            ),
        )
        repeat(3) { server.enqueue(MockResponse().setBody(Buffer().write(fakeApkBytes))) }
        server.start()

        try {
            val updatesDir = tempFolder.newFolder("updates-reject")
            val fingerprint = updateDigestHex(MessageDigest.getInstance("SHA-256").digest("fixture signer".encodeToByteArray()))
            val app = RavenAppInfo("1.0.0", 1L, false, "com.raven.app", releaseCertSha256 = fingerprint)
            val state = InMemoryUpdateStateStore()
            val client = RavenHttpClient()
            var candidatePackage = app.packageName
            var pinnedCert = fingerprint
            val updater = RavenUpdater(
                appInfo = app,
                metadataClient = client,
                downloadClient = client,
                updatesDir = updatesDir,
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) {
                        if (candidatePackage != app.packageName) {
                            throw UpdateVerificationException("安装包应用 ID 不匹配：$candidatePackage")
                        }
                        if (!AndroidApkSignatureVerifier.isCandidateSignatureAccepted(
                                isDebug = app.isDebug,
                                expectedReleaseCertSha256 = pinnedCert,
                                candidateCerts = setOf(fingerprint),
                                installedCerts = setOf(fingerprint),
                                exactMatchLegacy = true,
                            )
                        ) {
                            throw UpdateVerificationException("安装包签名校验未通过，已取消安装")
                        }
                    }
                },
                stateStore = state,
                dispatchers = mainDispatcherRule.appDispatchers,
                releasesApiBaseUrlOverride = server.url("/repos/ywclgl258/raven/releases").toString(),
                usableSpaceBytes = { it.usableSpace },
            )

            suspend fun assertRejected(candidate: RavenReleaseInfo, reason: String) {
                try {
                    updater.downloadAndVerify(candidate)
                    throw AssertionError("Unexpected verified APK for $reason")
                } catch (failure: UpdateVerificationException) {
                    assertTrue(failure.message, failure.message.orEmpty().contains(reason))
                }
                assertEquals(PersistedUpdateState(), state.read())
                assertFalse(updatesDir.walkTopDown().any(File::isFile))
            }
            assertRejected(release, "SHA-256")
            val matchingDigest = release.copy(asset = release.asset.copy(
                expectedSha256 = updateDigestHex(MessageDigest.getInstance("SHA-256").digest(fakeApkBytes)),
            ))
            candidatePackage = "com.raven.app.debug"
            assertRejected(matchingDigest, candidatePackage)
            candidatePackage = app.packageName
            assertTrue(
                AndroidApkSignatureVerifier.isCandidateSignatureAccepted(
                    isDebug = app.isDebug,
                    expectedReleaseCertSha256 = pinnedCert,
                    candidateCerts = setOf(fingerprint),
                    installedCerts = setOf(fingerprint),
                    exactMatchLegacy = true,
                ),
            )
            pinnedCert = wrongSha256
            assertRejected(matchingDigest, "签名校验未通过")
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `oversized manifest assets and downloads without enough disk space are rejected before requesting bytes`() = runTest {
        val limit = RavenUpdater.MAX_APK_BYTES
        val oversized = GitHubReleaseAssetDto(id = 1, name = "raven-arm64-v8a.apk", size = Long.MAX_VALUE)
        val valid = GitHubReleaseAssetDto(id = 2, name = "raven-universal.apk", size = limit)
        assertEquals(valid, RavenUpdater.selectReleaseAsset(listOf(oversized, valid), supportedAbis = listOf("arm64-v8a")))

        val updatesDir = tempFolder.newFolder("download-budget")
        val client = RavenHttpClient(dns = Dns { error("unexpected APK request") })
        val updater = RavenUpdater(
            appInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app"),
            metadataClient = client,
            downloadClient = client,
            updatesDir = updatesDir,
            signatureVerifier = object : ApkSignatureVerifier {
                override fun verify(apkFile: File, releaseTag: String) = error("unexpected signature verification")
            },
            stateStore = InMemoryUpdateStateStore(),
            dispatchers = mainDispatcherRule.appDispatchers,
            usableSpaceBytes = { target ->
                assertTrue(target.isDirectory)
                limit - 1L
            },
        )

        val tooLarge = runCatching { updater.downloadAndVerify(releaseWithSize(limit + 1L)) }.exceptionOrNull()
        assertTrue(tooLarge is UpdateVerificationException)
        val noSpace = runCatching { updater.downloadAndVerify(releaseWithSize(limit)) }.exceptionOrNull()
        assertTrue(noSpace is IOException && noSpace.message.orEmpty().contains("空间不足"))
        assertFalse(updatesDir.walkTopDown().any { it.isFile })
    }

    @Test
    fun `chunked APK cannot exceed the declared size or leave a partial file`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setChunkedBody("0123456789", 3))
            server.start()
            val updatesDir = tempFolder.newFolder("chunked-apk")
            val client = RavenHttpClient()
            val updater = RavenUpdater(
                appInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app"),
                metadataClient = client,
                downloadClient = client,
                updatesDir = updatesDir,
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) = error("unexpected signature verification")
                },
                stateStore = InMemoryUpdateStateStore(),
                dispatchers = mainDispatcherRule.appDispatchers,
                releasesApiBaseUrlOverride = server.url("/releases").toString(),
                usableSpaceBytes = { it.usableSpace },
            )
            val failure = runCatching { updater.downloadAndVerify(releaseWithSize(5L)) }.exceptionOrNull()
            assertTrue(failure is UpdateVerificationException)
            assertFalse(updatesDir.walkTopDown().any { it.isFile })
        }
    }

    @Test
    fun `cancelled download cleans up and retry keeps checks serialized through state publication`() = runTest {
        MockWebServer().use { server ->
            val body = "test APK content"
            repeat(2) { server.enqueue(MockResponse().setBody(body)) }
            server.enqueue(MockResponse().setResponseCode(500))
            server.start()

            val updatesDir = tempFolder.newFolder("updates-cancel")
            val persisted = InMemoryUpdateStateStore()
            val publishing = CompletableDeferred<Unit>()
            val finishPublication = CompletableDeferred<Unit>()
            val stateStore = object : UpdateStateStore by persisted {
                override suspend fun write(state: PersistedUpdateState) {
                    publishing.complete(Unit)
                    finishPublication.await()
                    persisted.write(state)
                }
            }
            val client = RavenHttpClient()
            var verifyCalls = 0
            val updater = RavenUpdater(
                appInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app", mirrorReleasesApiBaseUrl = null),
                metadataClient = client,
                downloadClient = client,
                updatesDir = updatesDir,
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) { verifyCalls += 1 }
                },
                stateStore = stateStore,
                dispatchers = mainDispatcherRule.appDispatchers,
                releasesApiBaseUrlOverride = server.url("/releases").toString(),
                usableSpaceBytes = { it.usableSpace },
            )
            val release = releaseWithSize(body.length.toLong())
            val cancelled = launch { updater.downloadAndVerify(release) { cancel() } }
            cancelled.join()

            assertTrue(cancelled.isCancelled)
            assertEquals(0, verifyCalls)
            assertEquals(PersistedUpdateState(), stateStore.read())
            assertFalse(updatesDir.walkTopDown().any(File::isFile))

            val retry = async { updater.downloadAndVerify(release) }
            publishing.await()
            try {
                assertEquals(UpdateCheckOutcome.Error("正在处理更新检查，请稍候"), updater.checkForUpdate(manual = true))
                val secondDownload = runCatching { updater.downloadAndVerify(release) }.exceptionOrNull()
                assertTrue(secondDownload is IllegalStateException)
                assertNull(stateStore.read().pendingTag)
            } finally {
                finishPublication.complete(Unit)
            }

            val apk = retry.await()
            assertEquals(body, apk.readText())
            assertEquals(1, verifyCalls)
            assertEquals(2, server.requestCount)
            assertEquals(apk.nameWithoutExtension, stateStore.read().pendingSha256)
        }
    }

    private fun releaseWithSize(size: Long) = RavenReleaseInfo(
        releaseId = 10L,
        tagName = "v1.1.0",
        title = "Raven 1.1.0",
        releaseNotes = "",
        htmlUrl = "",
        asset = RavenReleaseAsset(10L, 20L, "raven-release.apk", size, "", null),
    )

    @Test
    fun `package version must match release tag and strictly advance installed code`() {
        AndroidApkSignatureVerifier.verifyReleaseVersion(15, 14, "0.9.2", "v0.9.2")
        for ((code, name) in listOf(14L to "0.9.2", 13L to "0.9.2", 15L to "0.9.1", 15L to null)) {
            org.junit.Assert.assertThrows(UpdateVerificationException::class.java) {
                AndroidApkSignatureVerifier.verifyReleaseVersion(code, 14, name, "v0.9.2")
            }
        }
    }

    @Test
    fun `chunked oversized release metadata is rejected before JSON decoding`() = runTest {
        MockWebServer().use { server ->
            val oversized = " ".repeat(RavenUpdater.MAX_METADATA_BYTES.toInt() + 1)
            server.enqueue(MockResponse().setChunkedBody(oversized, 8192))
            server.start()
            val client = RavenHttpClient()
            val updater = RavenUpdater(
                appInfo = RavenAppInfo("1.0.0", 1L, isDebug = false, packageName = "com.raven.app", mirrorReleasesApiBaseUrl = null),
                metadataClient = client, downloadClient = client, updatesDir = tempFolder.newFolder("metadata-limit"),
                signatureVerifier = object : ApkSignatureVerifier {
                    override fun verify(apkFile: File, releaseTag: String) = Unit
                },
                stateStore = InMemoryUpdateStateStore(), dispatchers = mainDispatcherRule.appDispatchers,
                releasesApiBaseUrlOverride = server.url("/releases").toString(),
            )
            val result = updater.checkForUpdate(manual = true) as UpdateCheckOutcome.Error
            assertTrue(result.message, result.message.contains("发布清单超过大小上限"))
        }
    }

    @Test
    fun `release APK signature verification requires pinned releaseCertSha256 in addition to installed cert`() {
        val pinnedCert = "1F9407377D2D3AB5C04527CF6E587F0B789BA8B971D60AD8F99360D05CA52F3A"
        val rogueCert = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

        // Release build signed with rogue cert even if matching installed rogue cert must be rejected
        assertFalse(
            AndroidApkSignatureVerifier.isCandidateSignatureAccepted(
                isDebug = false,
                expectedReleaseCertSha256 = pinnedCert,
                candidateCerts = setOf(rogueCert),
                installedCerts = setOf(rogueCert),
                exactMatchLegacy = false,
            ),
        )

        // Release build matching both installed signer and pinned cert (case-insensitive) passes
        assertTrue(
            AndroidApkSignatureVerifier.isCandidateSignatureAccepted(
                isDebug = false,
                expectedReleaseCertSha256 = pinnedCert,
                candidateCerts = setOf(pinnedCert.lowercase(Locale.ROOT)),
                installedCerts = setOf(pinnedCert.lowercase(Locale.ROOT)),
                exactMatchLegacy = true,
            ),
        )

        // Debug build ignores pinned releaseCertSha256 and checks installed debug cert
        assertTrue(
            AndroidApkSignatureVerifier.isCandidateSignatureAccepted(
                isDebug = true,
                expectedReleaseCertSha256 = pinnedCert,
                candidateCerts = setOf(rogueCert),
                installedCerts = setOf(rogueCert),
                exactMatchLegacy = false,
            ),
        )
    }
}
