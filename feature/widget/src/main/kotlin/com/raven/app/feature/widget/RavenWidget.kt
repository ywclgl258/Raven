package com.raven.app.feature.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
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
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val shortcuts = widgetShortcuts.map { (label, uri) -> label to shortcutIntent(context, uri) }
        provideContent { RavenWidgetContent(shortcuts) }
    }
}

internal val widgetShortcuts = listOf(
    R.string.widget_continue to "raven://shortcut/reading",
    R.string.widget_downloads to "raven://shortcut/downloads",
    R.string.widget_search to "raven://shortcut/search",
)

internal fun showWidgetTitle(height: Dp): Boolean = height >= 164.dp

@Composable
private fun RavenWidgetContent(shortcuts: List<Pair<Int, Intent>>) {
    val context = LocalContext.current
    val showTitle = showWidgetTitle(LocalSize.current.height)
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(ColorProvider(Color(WIDGET_CANVAS)))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        if (showTitle) {
            Text(
                context.getString(R.string.widget_title),
                modifier = GlanceModifier.padding(horizontal = 8.dp),
                style = TextStyle(color = ColorProvider(Color(WIDGET_CRIMSON)), fontSize = 13.sp),
            )
        }
        shortcuts.forEach { (label, intent) ->
            Box(
                modifier = GlanceModifier.fillMaxWidth().defaultWeight().clickable(actionStartActivity(intent)),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    text = context.getString(label),
                    style = TextStyle(color = ColorProvider(Color(WIDGET_INK)), fontSize = 14.sp),
                    modifier = GlanceModifier.padding(horizontal = 8.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

private fun shortcutIntent(context: Context, uri: String): Intent =
    Intent(Intent.ACTION_VIEW, uri.toUri())
        .setClassName(context.packageName, "com.raven.app.LauncherShortcutEntry")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

class RavenWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RavenWidget()
}

private val WIDGET_CANVAS: Int get() = RavenWidgetTokens.CanvasArgb
private val WIDGET_INK: Int get() = RavenWidgetTokens.InkPrimaryArgb
private val WIDGET_CRIMSON: Int get() = RavenWidgetTokens.CrimsonArgb
