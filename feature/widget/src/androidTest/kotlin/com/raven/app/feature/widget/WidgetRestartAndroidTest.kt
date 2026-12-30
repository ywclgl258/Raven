package com.raven.app.feature.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Process
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import androidx.glance.appwidget.compose
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run with "-e widgetPhase before" and then "after" to verify two independent instrumentation processes. */
@RunWith(AndroidJUnit4::class)
class WidgetRestartAndroidTest {
    @Test
    fun registeredReceiverRendersActionableShortcutsAfterRestart() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.raven.app.feature.widget.test")
        val component = ComponentName(context, RavenWidgetReceiver::class.java)
        val provider = AppWidgetManager.getInstance(context).installedProviders.single { it.provider == component }
        assertEquals(context.getString(R.string.widget_label), provider.loadLabel(context.packageManager))
        val shortcuts = listOf(R.string.widget_continue, R.string.widget_downloads, R.string.widget_search)
            .map { context.getString(it) }
        for (size in listOf(DpSize(220.dp, 184.dp), DpSize(280.dp, 120.dp))) {
            val widget = RavenWidgetReceiver().glanceAppWidget
            val remote = withTimeout(15_000) { widget.compose(context, size = size) }
            withContext(Dispatchers.Main) {
                val root = remote.apply(context, FrameLayout(context))
                val labels = root.allViews.filterIsInstance<TextView>().filter { it.text.isNotEmpty() }.toList()
                val expected = if (size.height == 184.dp) listOf(context.getString(R.string.widget_title)) + shortcuts else shortcuts
                assertEquals(expected, labels.map { it.text.toString() })
                labels.takeLast(3).forEach { label ->
                    val ancestors = generateSequence<View>(label) { it.parent as? View }
                    assertTrue("No action for ${label.text}", ancestors.any(View::hasOnClickListeners))
                }
            }
        }
        val marker = context.filesDir.resolve("widget-test.pid")
        when (val phase = InstrumentationRegistry.getArguments().getString("widgetPhase")) {
            null -> Unit
            "before" -> marker.writeText(Process.myPid().toString())
            "after" -> {
                assertNotEquals(marker.readText().toInt(), Process.myPid())
                assertTrue(marker.delete())
            }
            else -> error("Unknown widget phase: $phase")
        }
    }
}
