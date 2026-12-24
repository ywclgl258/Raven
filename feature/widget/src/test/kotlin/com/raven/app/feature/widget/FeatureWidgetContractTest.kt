package com.raven.app.feature.widget

import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Contract tests for the Glance home-screen widget. Glance itself requires an Android runtime, so
 * these tests pin the two files that actually define the widget surface for the OS — the
 * `appwidget-provider` metadata and the manifest receiver registration — and verify the receiver
 * wiring, all on the JVM without a device or network.
 */
class FeatureWidgetContractTest {
    @Test
    fun titleFitsAtTheBoundaryAndShortcutsStayInOrder() {
        assertFalse(showWidgetTitle(0.dp))
        assertFalse(isHorizontalWidgetLayout(0.dp, 0.dp))
        assertFalse(showWidgetTitle(163.dp))
        assertTrue(showWidgetTitle(164.dp))
        assertTrue(showWidgetTitle(240.dp))
        assertEquals(
            listOf(
                R.string.widget_continue to "raven://shortcut/reading",
                R.string.widget_downloads to "raven://shortcut/downloads",
                R.string.widget_search to "raven://shortcut/search",
            ),
            widgetShortcuts,
        )
        assertEquals(
            listOf(R.drawable.ic_widget_continue, R.drawable.ic_widget_downloads, R.drawable.ic_widget_search),
            widgetShortcuts.map { (label, _) -> widgetShortcutIcons.getValue(label) },
        )
    }


    private fun moduleFile(relative: String): File {
        val direct = File(relative)
        if (direct.isFile) return direct
        val moduleDir = File(System.getProperty("user.dir") ?: ".")
        val candidate = File(moduleDir, relative)
        check(candidate.isFile) { "Missing widget resource $relative (cwd=${moduleDir.absolutePath})" }
        return candidate
    }

    private fun parse(relative: String): Element {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(moduleFile(relative))
        return doc.documentElement
    }

    private fun Element.child(tag: String): Element? =
        childNodes.let { nodes ->
            (0 until nodes.length)
                .map { nodes.item(it) }
                .filterIsInstance<Element>()
                .firstOrNull { it.tagName == tag }
        }

    @Test
    fun `appwidget provider metadata keeps a resizable home-screen widget contract`() {
        val root = parse("src/main/res/xml/raven_widget_info.xml")

        assertEquals("appwidget-provider", root.tagName)
        assertEquals("180dp", root.getAttribute("android:minWidth"))
        assertEquals("110dp", root.getAttribute("android:minHeight"))
        assertEquals("3", root.getAttribute("android:targetCellWidth"))
        assertEquals("2", root.getAttribute("android:targetCellHeight"))
        assertEquals("horizontal|vertical", root.getAttribute("android:resizeMode"))
        assertEquals("home_screen", root.getAttribute("android:widgetCategory"))
        assertEquals("@string/widget_description", root.getAttribute("android:description"))
        assertEquals("@layout/glance_default_loading_layout", root.getAttribute("android:initialLayout"))
    }

    @Test
    fun `manifest registers an exported receiver with the APPWIDGET_UPDATE filter and provider metadata`() {
        val root = parse("src/main/AndroidManifest.xml")
        val application = requireNotNull(root.child("application"))
        val receiver = requireNotNull(application.child("receiver"))

        assertEquals(".RavenWidgetReceiver", receiver.getAttribute("android:name"))
        assertEquals("true", receiver.getAttribute("android:exported"))
        assertEquals("@string/widget_label", receiver.getAttribute("android:label"))

        val intentFilter = requireNotNull(receiver.child("intent-filter"))
        val action = requireNotNull(intentFilter.child("action"))
        assertEquals("android.appwidget.action.APPWIDGET_UPDATE", action.getAttribute("android:name"))

        val metaData = requireNotNull(receiver.child("meta-data"))
        assertEquals("android.appwidget.provider", metaData.getAttribute("android:name"))
        assertEquals("@xml/raven_widget_info", metaData.getAttribute("android:resource"))
    }

    @Test
    fun `receiver is a Glance receiver that serves the Raven widget`() {
        assertTrue(GlanceAppWidgetReceiver::class.java.isAssignableFrom(RavenWidgetReceiver::class.java))
        assertTrue(GlanceAppWidget::class.java.isAssignableFrom(RavenWidget::class.java))

        val receiver = RavenWidgetReceiver()
        assertNotNull(receiver.glanceAppWidget)
        assertTrue(receiver.glanceAppWidget is RavenWidget)
        val recreated = RavenWidgetReceiver().glanceAppWidget
        assertNotSame(receiver.glanceAppWidget, recreated)
        assertTrue(recreated is RavenWidget)
        assertEquals(SizeMode.Exact, recreated.sizeMode)

        // The widget needs only platform UI and theme imports to present local shortcuts.
        val source = moduleFile("src/main/kotlin/com/raven/app/feature/widget/RavenWidget.kt")
        val imports = source.readLines().map(String::trim).filter { it.startsWith("import ") }
        val allowed = listOf(
            "import android.content.",
            "import androidx.compose.",
            "import androidx.core.net.toUri",
            "import androidx.glance.",
            "import com.raven.app.core.designsystem.",
        )
        assertTrue(imports.isNotEmpty())
        assertEquals(emptyList<String>(), imports.filterNot { line -> allowed.any(line::startsWith) })
    }

    @Test
    fun `widget strings file declares every label referenced by the widget surface`() {
        val root = parse("src/main/res/values/strings.xml")
        val names = (0 until root.childNodes.length)
            .map { root.childNodes.item(it) }
            .filterIsInstance<Element>()
            .filter { it.tagName == "string" }
            .map { it.getAttribute("name") }
            .toSet()

        listOf("widget_label", "widget_description", "widget_title", "widget_continue", "widget_downloads", "widget_search")
            .forEach { expected -> assertTrue("Missing $expected", expected in names) }
    }

    @Test
    fun `horizontal widget layout triggers cleanly on wide short sizes and vector drawables exist`() {
        assertFalse(isHorizontalWidgetLayout(180.dp, 110.dp))
        assertFalse(isHorizontalWidgetLayout(249.dp, 110.dp))
        assertFalse(isHorizontalWidgetLayout(260.dp, 140.dp))
        assertTrue(isHorizontalWidgetLayout(250.dp, 139.dp))

        listOf(
            "src/main/res/drawable/ic_widget_continue.xml",
            "src/main/res/drawable/ic_widget_downloads.xml",
            "src/main/res/drawable/ic_widget_search.xml",
        ).forEach { path ->
            assertTrue("Missing drawable $path", moduleFile(path).isFile)
        }
    }
}
