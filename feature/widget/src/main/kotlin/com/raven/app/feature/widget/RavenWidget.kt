package com.raven.app.feature.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.action.clickable
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.raven.app.core.designsystem.theme.RavenWidgetTokens

/** Home-screen shortcut widget: continue reading, offline downloads, cross-site search. */
class RavenWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val reading = shortcutIntent(context, "raven://shortcut/reading")
        val downloads = shortcutIntent(context, "raven://shortcut/downloads")
        val search = shortcutIntent(context, "raven://shortcut/search")
        provideContent { RavenWidgetContent(reading, downloads, search) }
    }
}

@Composable
private fun RavenWidgetContent(reading: Intent, downloads: Intent, search: Intent) {
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Color(WIDGET_CANVAS)))
            .padding(12.dp),
    ) {
        Text("Raven", style = TextStyle(color = ColorProvider(Color(WIDGET_CRIMSON)), fontSize = 13.sp))
        WidgetActionRow("继续阅读", reading)
        WidgetActionRow("离线下载", downloads)
        WidgetActionRow("跨站搜索", search)
    }
}

@Composable
private fun WidgetActionRow(label: String, intent: Intent) {
    Text(
        text = label,
        style = TextStyle(color = ColorProvider(Color(WIDGET_INK)), fontSize = 14.sp),
        modifier = GlanceModifier.fillMaxWidth().padding(vertical = 4.dp)
            .clickable(actionStartActivity(intent)),
    )
}

private fun shortcutIntent(context: Context, uri: String): Intent =
    Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        .setClassName(context.packageName, "com.raven.app.LauncherShortcutEntry")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

class RavenWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RavenWidget()
}

private val WIDGET_CANVAS: Int get() = RavenWidgetTokens.CanvasArgb
private val WIDGET_INK: Int get() = RavenWidgetTokens.InkPrimaryArgb
private val WIDGET_CRIMSON: Int get() = RavenWidgetTokens.CrimsonArgb
