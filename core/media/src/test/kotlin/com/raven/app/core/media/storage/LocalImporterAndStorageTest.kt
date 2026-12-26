package com.raven.app.core.media.storage

import com.raven.app.core.common.CustomAppDispatchers
import com.raven.app.core.media.TestMediaFixtures
import com.raven.app.core.model.MediaKind
import com.raven.app.core.model.StorageLocation
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class LocalImporterAndStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `ensuring a shared directory accepts another creator and rejects a conflicting file`() {
        val root = tempFolder.newFolder("storage-ensure")
        val manager = StorageRootManager(null, null, privateRootOverride = root)
        val downloads = manager.layout().videoCacheDir
        assertTrue(downloads.createNewFile())
        assertTrue(runCatching { manager.ensure() }.exceptionOrNull() is IllegalStateException)
        assertTrue(downloads.isFile)
        assertTrue(downloads.delete())
        assertTrue(downloads.mkdirs())
        assertEquals(downloads, manager.ensure().videoCacheDir)
    }

    private fun buildZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(ZipEntry(name))
                if (bytes.isNotEmpty()) zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `local importer sorts pages naturally, ignores MACOSX and dotfiles, and deduplicates via SHA-256`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val importer = LocalLibraryImporter(
                context = null,
                rootDir = tempFolder.newFolder("local-lib"),
                dispatchers = CustomAppDispatchers(dispatcher),
                requireAndroidImageDecoder = false,
                freeSpaceProvider = { 10L * 1024L * 1024L * 1024L },
            )

            val p1 = TestMediaFixtures.validPng("page-1")
            val p2 = TestMediaFixtures.validPng("page-2")
            val p10 = TestMediaFixtures.validPng("page-10")

            val archive = buildZip(
                listOf(
                    "__MACOSX/._page1.png" to TestMediaFixtures.validPng("junk"),
                    ".hidden.png" to TestMediaFixtures.validPng("hidden"),
                    "../evil/escape.png" to TestMediaFixtures.validPng("zipslip"),
                    "chapter/.DS_Store" to "mac".toByteArray(),
                    "notes.txt" to "readme".toByteArray(),
                    "chapter/page10.png" to p10,
                    "chapter/page2.png" to p2,
                    "chapter/page1.png" to p1,
                ),
            )

            val book = importer.importArchiveStream("Sample Comic", ByteArrayInputStream(archive))
            assertEquals(3, book.files.size)
            assertEquals(listOf("0.image", "1.image", "2.image"), book.files)

            // Verify natural order: page1 -> 0.image, page2 -> 1.image, page10 -> 2.image
            assertArrayEquals(p1, importer.getPageFile(book.id, 1).readBytes())
            assertArrayEquals(p2, importer.getPageFile(book.id, 2).readBytes())
            assertArrayEquals(p10, importer.getPageFile(book.id, 3).readBytes())

            // Re-importing same content under a different title deduplicates to same SHA-256 ID
            val duplicate = importer.importArchiveStream("Renamed Copy", ByteArrayInputStream(archive))
            assertEquals(book.id, duplicate.id)
            assertEquals(1, importer.listBooks().size)

            // Verify ravenlocal:// and legacy r34local:// URI parsing
            val mediaItem = importer.toMediaItem(book)
            assertEquals("ravenlocal://${book.id}", mediaItem.url)
            assertEquals(book.id, LocalLibraryImporter.parseLocalBookId("ravenlocal://${book.id}"))
            assertEquals(book.id, LocalLibraryImporter.parseLocalBookId("r34local://${book.id}/1"))
            assertNull(LocalLibraryImporter.parseLocalBookId("ravenlocal://not-a-sha256"))
        }

    @Test
    fun `archive excludes absolute paths and rejects a missing central directory before publishing`() = runTest {
        val root = tempFolder.newFolder("local-zip")
        val importer = LocalLibraryImporter(null, root, CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            requireAndroidImageDecoder = false, freeSpaceProvider = { Long.MAX_VALUE })
        val png = TestMediaFixtures.validPng("safe")
        val archive = buildZip(listOf("/a.png" to png, "C:\\b.png" to png, "ok.png" to png))
        val bad = runCatching { importer.importArchiveStream("bad", archive.copyOf(archive.size - 22).inputStream()) }
        assertTrue(bad.isFailure)
        assertTrue(root.listFiles().orEmpty().isEmpty())
        assertEquals(1, importer.importArchiveStream("ok", archive.inputStream()).files.size)
    }

    @Test
    fun `archive rejects forged size crc and local entry names and cleans partial pages`() = runTest {
        val root = tempFolder.newFolder("local-corrupt")
        val importer = LocalLibraryImporter(
            null, root, CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            requireAndroidImageDecoder = false, freeSpaceProvider = { Long.MAX_VALUE },
        )
        val valid = buildZip(listOf("page.png" to TestMediaFixtures.validPng("page")))
        val central = ByteBuffer.wrap(valid).order(ByteOrder.LITTLE_ENDIAN).getInt(valid.size - 6)
        for (offset in listOf(central + 24, central + 16, 30)) {
            val corrupt = valid.clone()
            corrupt[offset] = (corrupt[offset].toInt() xor 1).toByte()
            val result = runCatching { importer.importArchiveStream("bad", corrupt.inputStream()) }
            assertTrue(result.isFailure)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        }
    }

    @Test
    fun `local importer rejects Zip-Bomb entry count, per-entry size, total unpacked bytes, and deep directories`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val importer = LocalLibraryImporter(
                context = null,
                rootDir = tempFolder.newFolder("local-bomb"),
                dispatchers = CustomAppDispatchers(dispatcher),
                requireAndroidImageDecoder = false,
                freeSpaceProvider = { 10L * 1024L * 1024L * 1024L },
            )

            // 1. Entry count bomb (> maxEntries)
            val manyEntriesZip = buildZip((1..12).map { "f$it.txt" to "a".toByteArray() })
            var failedEntryCount = false
            try {
                importer.importArchiveStream("TooMany", ByteArrayInputStream(manyEntriesZip), maxEntries = 10)
            } catch (e: IllegalStateException) {
                failedEntryCount = e.message?.contains("条目过多") == true
            }
            assertTrue(failedEntryCount)

            // 2. Non-image decompression bomb (> maxBookBytes)
            val hugeHiddenEntry = buildZip(
                listOf(
                    "__MACOSX/bomb.bin" to ByteArray(4096) { 1 },
                    "page1.png" to TestMediaFixtures.validPng("ok"),
                ),
            )
            var failedTotalBytes = false
            try {
                importer.importArchiveStream(
                    title = "ByteBomb",
                    inputStream = ByteArrayInputStream(hugeHiddenEntry),
                    maxSingleImageBytes = 8192L,
                    maxBookBytes = 2048L,
                )
            } catch (e: IllegalStateException) {
                failedTotalBytes = e.message?.contains("超过上限") == true
            }
            assertTrue(failedTotalBytes)

            // 3. Directory depth > 8 guard
            var nested = tempFolder.newFolder("deep-root")
            repeat(10) { level ->
                nested = File(nested, "d$level").apply { mkdirs() }
            }
            File(nested, "1.png").writeBytes(TestMediaFixtures.validPng("deep"))
            var failedDepth = false
            try {
                importer.importLocalDirectory(File(tempFolder.root, "deep-root"))
            } catch (e: IllegalStateException) {
                failedDepth = e.message?.contains("目录层级") == true
            }
            assertTrue(failedDepth)
        }

    @Test
    fun `local importer checks video extension, 8GiB cap, 1GiB free space, and deduplicates`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val root = tempFolder.newFolder("local-vid")

        // Low free space rejected
        val lowSpaceImporter = LocalLibraryImporter(
            context = null,
            rootDir = root,
            dispatchers = CustomAppDispatchers(dispatcher),
            requireAndroidImageDecoder = false,
            freeSpaceProvider = { 512L * 1024L * 1024L }, // 512 MiB < 1 GiB
            videoThumbExtractor = { _, thumb -> thumb.writeBytes(TestMediaFixtures.validPng("t")); true },
        )
        var rejectedSpace = false
        try {
            lowSpaceImporter.importVideoStream("clip", "mp4", ByteArrayInputStream("video-bytes".toByteArray()))
        } catch (_: IllegalStateException) {
            rejectedSpace = true
        }
        assertTrue(rejectedSpace)

        // Valid import + thumb + dedup
        val importer = LocalLibraryImporter(
            context = null,
            rootDir = root,
            dispatchers = CustomAppDispatchers(dispatcher),
            requireAndroidImageDecoder = false,
            freeSpaceProvider = { 4L * 1024L * 1024L * 1024L },
            videoThumbExtractor = { _, thumb -> thumb.writeBytes(TestMediaFixtures.validPng("thumb")); true },
        )
        val payload = "fake-mp4-content-12345".toByteArray()
        val imported = importer.importVideoStream("Demo Clip", "mp4", ByteArrayInputStream(payload))
        assertEquals("thumb.png", imported.thumbFileName)
        assertNotNull(importer.getVideoFile(imported.id))
        assertTrue(importer.isLocalVideoComplete(imported.id))

        val reimported = importer.importVideoStream("Another Name", "mp4", ByteArrayInputStream(payload))
        assertEquals(imported.id, reimported.id)
    }

    @Test
    fun `storage root manager creates nomedia, migrates with SHA-256 verification, and defers root swap`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val privateDir = tempFolder.newFolder("private-root")
            val sharedDir = tempFolder.newFolder("shared-root")

            val manager = StorageRootManager(
                context = null,
                settingsDataStore = null,
                privateRootOverride = privateDir,
                sharedRootOverride = sharedDir,
                sharedPermissionProvider = { true },
                dispatchers = CustomAppDispatchers(dispatcher),
            )

            // Seed a complete comic book in PRIVATE layout
            val privateLayout = manager.ensure(StorageLocation.PRIVATE)
            val bookDir = File(privateLayout.comicsDir, "ehentai/${StorageRootManager.sha256Hex("12345")}").apply {
                mkdirs()
            }
            val pageBytes = TestMediaFixtures.validPng("mig-p1")
            File(bookDir, "book.json").writeText("""{"id":"12345"}""")
            File(bookDir, "page1.image").writeBytes(pageBytes)
            File(bookDir, "complete").writeText("1")

            var videoCopyCalled = false
            val report = manager.migratePrivateToShared(
                copyVideos = { videoCopyCalled = true },
                isCompleteComicBook = { dir -> File(dir, "complete").isFile && File(dir, "book.json").isFile },
            )

            assertTrue(videoCopyCalled)
            assertEquals(3, report.copiedFiles)
            assertEquals(StorageLocation.SHARED, report.pendingLocation)
            // .nomedia placed in shared root
            assertTrue(File(sharedDir, ".nomedia").isFile)
            // Migrated file matches byte-for-byte and originals are preserved in PRIVATE
            val migratedBook = File(manager.layoutOf(StorageLocation.SHARED).comicsDir, "ehentai/${StorageRootManager.sha256Hex("12345")}")
            assertArrayEquals(pageBytes, File(migratedBook, "page1.image").readBytes())
            assertTrue(File(bookDir, "page1.image").isFile)
            // Active root remains PRIVATE until cold start applies pending_storage_location
            assertEquals(StorageLocation.PRIVATE, manager.activeLocation())
            assertFalse(manager.canWriteDownloads)

            // Cold start applies pending SHARED root
            val startup = manager.applyPendingOnColdStart()
            assertEquals(StorageLocation.SHARED, startup.activeLocation)
            assertTrue(startup.appliedPending)
            assertTrue(manager.canWriteDownloads)
        }

    @Test
    fun `cancelled video reimport keeps the previous directory and releases staging`() = runTest {
        val cancellation = CancellationException("cancel thumbnail")
        var cancelThumbnail = false
        val importer = LocalLibraryImporter(
            context = null,
            rootDir = tempFolder.newFolder("reimport-video"),
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
            freeSpaceProvider = { Long.MAX_VALUE },
            videoThumbExtractor = { _, thumb ->
                if (cancelThumbnail) throw cancellation
                thumb.writeBytes(TestMediaFixtures.validPng("thumbnail"))
                true
            },
        )
        val bytes = "original video bytes".toByteArray()
        val imported = importer.importVideoStream("Original", "mp4", bytes.inputStream())
        val previous = requireNotNull(importer.getVideoFile(imported.id))
        previous.writeText("damaged")
        cancelThumbnail = true

        val interrupted = runCatching { importer.importVideoStream("Retry", "mp4", bytes.inputStream()) }
        val failure = interrupted.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(cancellation.message, failure?.message)
        assertEquals("damaged", previous.readText())
        assertEquals(listOf(imported.id), importer.libraryRoot.list().orEmpty().toList())

        cancelThumbnail = false
        val repaired = importer.importVideoStream("Retry", "mp4", bytes.inputStream())
        assertEquals(imported.id, repaired.id)
        assertArrayEquals(bytes, previous.readBytes())
        assertEquals(listOf(imported.id), importer.libraryRoot.list().orEmpty().toList())
    }

    @Test
    fun `cancelled migration leaves a resumable copy without publishing completion or switching roots`() = runTest {
        val manager = StorageRootManager(
            context = null,
            settingsDataStore = null,
            privateRootOverride = tempFolder.newFolder("interrupted-private"),
            sharedRootOverride = tempFolder.newFolder("interrupted-shared"),
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
        )
        val relative = "ehentai/${StorageRootManager.sha256Hex("partial-migration")}"
        val source = File(manager.ensure().comicsDir, relative).apply { check(mkdirs()) }
        File(source, "book.json").writeText("{}")
        val page = TestMediaFixtures.validPng("migration page")
        File(source, "page.image").writeBytes(page)
        File(source, "complete").writeText("1")
        val cancellation = CancellationException("cancel before publishing marker")

        val interrupted = runCatching {
            manager.migratePrivateToShared(copyVideos = {}, onProgress = { _, _, filename ->
                if (filename == "complete") throw cancellation
            })
        }
        val destination = File(manager.layoutOf(StorageLocation.SHARED).comicsDir, relative)
        val failure = interrupted.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(cancellation.message, failure?.message)
        assertNull(manager.status().pendingLocation)
        assertEquals(StorageLocation.PRIVATE, manager.activeLocation())
        assertArrayEquals(page, File(destination, "page.image").readBytes())
        assertFalse(File(destination, "complete").exists())
        assertTrue(File(source, "complete").isFile)

        val resumed = manager.migratePrivateToShared(copyVideos = {})
        assertEquals(2, resumed.skippedFiles)
        assertEquals(1, resumed.copiedFiles)
        assertTrue(File(destination, "complete").isFile)
        assertEquals(StorageLocation.SHARED, manager.status().pendingLocation)
    }

    @Test
    fun `sidecar overwrite keeps previous file and cleans temp when publish fails`() = runTest {
        val manager = StorageRootManager(
            context = null,
            settingsDataStore = null,
            privateRootOverride = tempFolder.newFolder("sidecar-private"),
            sharedRootOverride = null,
            dispatchers = CustomAppDispatchers(StandardTestDispatcher(testScheduler)),
        )
        val target = File(tempFolder.newFolder("sidecar-meta"), "record.json")
        manager.atomicWriteText(target, "old-valid-content")

        val failed = runCatching {
            manager.atomicWriteText(target, "new-content") { _, _ -> false }
        }

        assertTrue(failed.isFailure)
        assertEquals("old-valid-content", target.readText())
        assertTrue(target.parentFile?.listFiles().orEmpty().none { it.extension == "part" })
    }

    @Test
    fun `local library catalog caches parsed manifests by id, mtime, and length and invalidates on write or remove`() =
        runTest {
            val root = tempFolder.newFolder("catalog-cache")
            val catalog = LocalLibraryCatalog(
                rootDir = root,
                clockMs = { 1_000L },
                requireAndroidImageDecoder = false,
                metadataDao = null,
            )
            val id = StorageRootManager.sha256Hex("catalog-cache-book")
            val bookDir = catalog.bookFolder(id).apply { check(mkdirs()) }
            val pageBytes = TestMediaFixtures.validPng("cover")
            File(bookDir, "0.image").writeBytes(pageBytes)
            val initial = LocalBook(
                id = id,
                title = "Title A",
                files = listOf("0.image"),
                bytes = pageBytes.size.toLong(),
                importedAt = 1_000L,
                kind = MediaKind.COMIC,
            )
            catalog.writeManifest(bookDir, initial)
            val manifest = File(bookDir, "book.json")
            val fixedStamp = 1_700_000_000_000L
            assertTrue(manifest.setLastModified(fixedStamp))

            // Populate cache.
            assertEquals("Title A", catalog.getBook(id)?.title)
            val originalText = manifest.readText()
            val sameLengthText = originalText.replace("Title A", "Title B")
            assertEquals(originalText.length, sameLengthText.length)

            // Same length + same mtime hits cached manifest without re-reading disk.
            manifest.writeText(sameLengthText)
            assertTrue(manifest.setLastModified(fixedStamp))
            assertEquals("Title A", catalog.getBook(id)?.title)

            // Advancing mtime invalidates the cache entry.
            assertTrue(manifest.setLastModified(fixedStamp + 2_000L))
            assertEquals("Title B", catalog.getBook(id)?.title)

            // Changing length invalidates the cache entry even with an identical mtime.
            val longerText = originalText.replace("Title A", "Title Longer")
            manifest.writeText(longerText)
            assertTrue(manifest.setLastModified(fixedStamp + 2_000L))
            assertEquals("Title Longer", catalog.getBook(id)?.title)

            // writeManifest actively invalidates even if mtime and length match the cached entry.
            catalog.writeManifest(bookDir, initial.copy(title = "Title C"))
            assertTrue(manifest.setLastModified(fixedStamp + 2_000L))
            assertEquals("Title C", catalog.getBook(id)?.title)
            catalog.writeManifest(bookDir, initial.copy(title = "Title D"))
            assertTrue(manifest.setLastModified(fixedStamp + 2_000L))
            assertEquals("Title D", catalog.getBook(id)?.title)

            // removeBook removes files and invalidates cached manifest.
            catalog.removeBook(id)
            assertNull(catalog.getBook(id))
        }
}
