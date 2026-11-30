package com.raven.app.core.designsystem.icon

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RavenIconsTest {

    @Test
    fun allRegisteredIcons_haveValidViewportGeometryAndLazyCaching() {
        val groups: List<Triple<String, Any, Boolean>> = listOf(
            Triple("Outlined", RavenIcons.Outlined, false),
            Triple("Filled", RavenIcons.Filled, false),
            Triple("AutoMirrored", RavenIcons.AutoMirrored, true),
        )

        val seenNames = mutableSetOf<String>()
        var totalIcons = 0

        for ((groupName, holder, expectedAutoMirror) in groups) {
            val getters = extractIconGetters(holder)
            assertTrue("Expected non-empty $groupName group", getters.isNotEmpty())

            for ((propName, getter) in getters) {
                val first = getter()
                val second = getter()
                assertNotNull("$groupName.$propName returned null", first)
                assertSame("$groupName.$propName should cache its ImageVector", first, second)

                val expectedName = "RavenIcons.$groupName.$propName"
                assertEquals(expectedName, first.name)
                assertTrue("Duplicate icon name $expectedName", seenNames.add(expectedName))

                assertEquals("$expectedName defaultWidth", 24.dp, first.defaultWidth)
                assertEquals("$expectedName defaultHeight", 24.dp, first.defaultHeight)
                assertEquals("$expectedName viewportWidth", 24f, first.viewportWidth, 0.001f)
                assertEquals("$expectedName viewportHeight", 24f, first.viewportHeight, 0.001f)
                assertEquals("$expectedName autoMirror", expectedAutoMirror, first.autoMirror)

                val paths = collectPaths(first.root)
                assertTrue("$expectedName must define at least one vector path", paths.isNotEmpty())

                for ((pathIdx, vectorPath) in paths.withIndex()) {
                    assertTrue(
                        "$expectedName path[$pathIdx] must have pathData",
                        vectorPath.pathData.isNotEmpty(),
                    )
                    assertTrue(
                        "$expectedName path[$pathIdx] must have fill or stroke",
                        vectorPath.fill != null || vectorPath.stroke != null,
                    )
                    for (node in vectorPath.pathData) {
                        assertPathNodeFiniteAndBounded("$expectedName path[$pathIdx]", node)
                    }
                }
                totalIcons++
            }
        }

        assertTrue("Expected at least 250 registered Raven icons, got $totalIcons", totalIcons >= 250)
    }

    @Test
    fun topNavigationPairs_provideDistinctOutlinedAndFilledGeometry() {
        val pairs = listOf(
            "Home" to (RavenIcons.Outlined.Home to RavenIcons.Filled.Home),
            "Explore" to (RavenIcons.Outlined.Explore to RavenIcons.Filled.Explore),
            "Search" to (RavenIcons.Outlined.Search to RavenIcons.Filled.Search),
            "VideoLibrary" to (RavenIcons.Outlined.VideoLibrary to RavenIcons.Filled.VideoLibrary),
            "Person" to (RavenIcons.Outlined.Person to RavenIcons.Filled.Person),
        )
        for ((label, pair) in pairs) {
            val (outlined, filled) = pair
            assertNotEquals("$label Outlined and Filled must differ", outlined, filled)
            assertFalse("$label Outlined should not autoMirror", outlined.autoMirror)
            assertFalse("$label Filled should not autoMirror", filled.autoMirror)
        }
    }

    @Test
    fun allRequiredApplicationIconSemantics_are100PercentCovered() {
        val outlinedNames = extractIconGetters(RavenIcons.Outlined).map { it.first }.toSet()
        val filledNames = extractIconGetters(RavenIcons.Filled).map { it.first }.toSet()
        val autoMirroredNames = extractIconGetters(RavenIcons.AutoMirrored).map { it.first }.toSet()
        val allNames = outlinedNames + filledNames + autoMirroredNames

        val requiredAutoMirrored = setOf(
            "ArrowBack",
            "Backspace",
            "ChromeReaderMode",
            "DriveFileMove",
            "KeyboardArrowRight",
            "List",
            "Login",
            "Logout",
            "MenuBook",
            "OpenInNew",
            "PlaylistAdd",
            "PlaylistAddCheck",
            "PlaylistPlay",
            "QueueMusic",
            "Sort",
            "VolumeDown",
            "VolumeOff",
            "VolumeUp",
        )
        val missingAutoMirrored = requiredAutoMirrored - autoMirroredNames
        assertEquals("Missing AutoMirrored icons", emptySet<String>(), missingAutoMirrored)

        val requiredFilled = setOf(
            "Bookmark",
            "Explore",
            "Forward10",
            "Home",
            "Person",
            "Replay10",
            "Search",
            "SkipNext",
            "SkipPrevious",
            "VideoLibrary",
        )
        val missingFilled = requiredFilled - filledNames
        assertEquals("Missing Filled icons", emptySet<String>(), missingFilled)

        val requiredSemantics = setOf(
            "Add", "AddLink", "AdminPanelSettings", "Apps", "Archive", "ArrowBack", "AspectRatio",
            "Audiotrack", "AutoAwesome", "AutoDelete", "AutoMode", "AutoStories", "Backspace",
            "Backup", "BarChart", "Bedtime", "Block", "BlurOn", "Bookmark", "BookmarkAdd",
            "BookmarkAdded", "BookmarkBorder", "Brightness6", "BrightnessHigh", "BrightnessLow",
            "BrightnessMedium", "BrokenImage", "BugReport", "Cached", "Cancel", "Cast",
            "CastConnected", "Category", "Check", "CheckBox", "CheckBoxOutlineBlank", "CheckCircle",
            "Checklist", "ChromeReaderMode", "CleaningServices", "Close", "CloudDone",
            "CloudDownload", "CloudOff", "CloudSync", "CloudUpload", "Collections",
            "CollectionsBookmark", "ContentCopy", "Contrast", "Cookie", "Crop", "DateRange",
            "Delete", "DeleteOutline", "DeleteSweep", "Description", "Devices", "DoneAll",
            "Download", "DriveFileMove", "Edit", "EnhancedEncryption", "ErrorOutline", "ExpandLess",
            "ExpandMore", "Explore", "FastForward", "FastRewind", "FavoriteBorder", "FileCopy",
            "FileOpen", "FileUpload", "FilterList", "Fingerprint", "Folder", "FolderOpen",
            "FolderShared", "FolderZip", "Forward10", "Fullscreen", "GraphicEq", "GridView",
            "Groups", "Hd", "Headphones", "HighQuality", "History", "Home", "Image", "ImageSearch",
            "Inbox", "Info", "KeyboardArrowDown", "KeyboardArrowRight", "KeyboardArrowUp",
            "LibraryAdd", "Link", "List", "LocalFireDepartment", "Lock", "LockOpen", "Login",
            "Logout", "ManageAccounts", "Memory", "MenuBook", "Mic", "MoreVert", "Movie",
            "NetworkCheck", "Notifications", "NotificationsActive", "NotificationsNone",
            "OfflinePin", "OpenInBrowser", "OpenInNew", "Palette", "Pause", "Person",
            "PhotoLibrary", "PictureInPictureAlt", "PlayArrow", "PlayCircle", "PlaylistAdd",
            "PlaylistAddCheck", "PlaylistPlay", "PrivacyTip", "Public", "PushPin", "QrCode2",
            "QrCodeScanner", "QueueMusic", "RadioButtonUnchecked", "Refresh",
            "RemoveCircleOutline", "Repeat", "RepeatOne", "Replay10", "RestartAlt", "Restore",
            "Save", "SaveAlt", "ScreenLockPortrait", "Search", "Security", "SelectAll", "Settings",
            "Share", "Shield", "Shuffle", "SkipNext", "SkipPrevious", "Sort", "Speed", "Star",
            "StopCircle", "Subscriptions", "Subtitles", "SubtitlesOff", "SwapHoriz", "SwapVert",
            "Swipe", "Sync", "SyncProblem", "SystemUpdate", "Tag", "ThumbUp", "TouchApp",
            "Translate", "TravelExplore", "Tune", "Upload", "UploadFile", "Verified",
            "VerifiedUser", "VerticalAlignTop", "VideoLibrary", "ViewAgenda", "Visibility",
            "VisibilityOff", "VolumeDown", "VolumeOff", "VolumeUp", "WarningAmber", "WatchLater",
            "Wifi", "WifiTethering", "ZoomOutMap",
        )
        val missingSemantics = requiredSemantics - allNames
        assertEquals("Missing semantic icons from full repo audit", emptySet<String>(), missingSemantics)
    }

    private fun extractIconGetters(holder: Any): List<Pair<String, () -> ImageVector>> =
        holder::class.java.declaredMethods
            .filter { method ->
                method.name.startsWith("get") &&
                    method.parameterCount == 0 &&
                    method.returnType == ImageVector::class.java
            }
            .sortedBy { it.name }
            .map { method ->
                val propertyName = method.name.removePrefix("get")
                propertyName to { method.invoke(holder) as ImageVector }
            }

    private fun collectPaths(group: VectorGroup): List<VectorPath> {
        val result = mutableListOf<VectorPath>()
        for (i in 0 until group.size) {
            when (val node = group[i]) {
                is VectorPath -> result += node
                is VectorGroup -> result += collectPaths(node)
            }
        }
        return result
    }

    private fun assertPathNodeFiniteAndBounded(label: String, node: PathNode) {
        fun check(coord: Float) {
            assertTrue("$label has non-finite coordinate $coord", coord.isFinite())
            assertTrue("$label coordinate $coord out of safe range (-2..26)", coord in -2f..26f)
        }
        when (node) {
            is PathNode.MoveTo -> { check(node.x); check(node.y) }
            is PathNode.LineTo -> { check(node.x); check(node.y) }
            is PathNode.HorizontalTo -> check(node.x)
            is PathNode.VerticalTo -> check(node.y)
            is PathNode.QuadTo -> { check(node.x1); check(node.y1); check(node.x2); check(node.y2) }
            is PathNode.CurveTo -> {
                check(node.x1); check(node.y1)
                check(node.x2); check(node.y2)
                check(node.x3); check(node.y3)
            }
            is PathNode.ArcTo -> {
                assertTrue("$label arc radius must be > 0", node.horizontalEllipseRadius > 0f && node.verticalEllipseRadius > 0f)
                assertTrue("$label arc theta finite", node.theta.isFinite())
                check(node.arcStartX)
                check(node.arcStartY)
            }
            else -> Unit
        }
    }
}
