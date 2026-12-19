package com.raven.app.feature.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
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

internal val widgetShortcutIcons: Map<Int, Int> = mapOf(
    R.string.widget_continue to R.drawable.ic_widget_continue,
    R.string.widget_downloads to R.drawable.ic_widget_downloads,
    R.string.widget_search to R.drawable.ic_widget_search,
)

internal fun showWidgetTitle(height: Dp): Boolean = height >= 164.dp

internal fun isHorizontalWidgetLayout(width: Dp, height: Dp): Boolean = width >= 250.dp && height < 140.dp

@Composable
private fun RavenWidgetContent(shortcuts: List<Pair<Int, Intent>>) {
    val context = LocalContext.current
    val size = LocalSize.current
    val showTitle = showWidgetTitle(size.height)
    val horizontal = isHorizontalWidgetLayout(size.width, size.height)
    val canvasColor = ColorProvider(day = Color(RavenWidgetTokens.CanvasDayArgb), night = Color(RavenWidgetTokens.CanvasNightArgb))
    val crimsonColor = ColorProvider(day = Color(RavenWidgetTokens.CrimsonTextDayArgb), night = Color(RavenWidgetTokens.CrimsonTextNightArgb))
    val surfaceColor = ColorProvider(day = Color(RavenWidgetTokens.Surface1DayArgb), night = Color(RavenWidgetTokens.Surface1NightArgb))
    val inkColor = ColorProvider(day = Color(RavenWidgetTokens.InkPrimaryDayArgb), night = Color(RavenWidgetTokens.InkPrimaryNightArgb))

    Column(
        modifier = GlanceModifier.fillMaxSize()
            .cornerRadius(RavenWidgetTokens.OuterCornerRadius)
            .background(canvasColor)
            .padding(RavenWidgetTokens.OuterPadding),
    ) {
        if (showTitle) {
            Text(
                context.getString(R.string.widget_title),
                modifier = GlanceModifier.padding(horizontal = 4.dp, vertical = 2.dp),
                style = TextStyle(color = crimsonColor, fontSize = 13.sp, fontWeight = FontWeight.Medium),
            )
            Spacer(modifier = GlanceModifier.height(6.dp))
        }
        if (horizontal) {
            Row(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                shortcuts.forEachIndexed { index, (label, intent) ->
                    if (index > 0) Spacer(modifier = GlanceModifier.width(8.dp))
                    WidgetShortcutTile(
                        labelRes = label,
                        intent = intent,
                        surfaceColor = surfaceColor,
                        inkColor = inkColor,
                        compactHorizontal = true,
                        modifier = GlanceModifier.fillMaxHeight().defaultWeight(),
                    )
                }
            }
        } else {
            Column(modifier = GlanceModifier.fillMaxWidth().defaultWeight()) {
                shortcuts.forEachIndexed { index, (label, intent) ->
                    if (index > 0) Spacer(modifier = GlanceModifier.height(6.dp))
                    WidgetShortcutTile(
                        labelRes = label,
                        intent = intent,
                        surfaceColor = surfaceColor,
                        inkColor = inkColor,
                        compactHorizontal = false,
                        modifier = GlanceModifier.fillMaxWidth().defaultWeight(),
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetShortcutTile(
    labelRes: Int,
    intent: Intent,
    surfaceColor: androidx.glance.unit.ColorProvider,
    inkColor: androidx.glance.unit.ColorProvider,
    compactHorizontal: Boolean,
    modifier: GlanceModifier = GlanceModifier,
) {
    val context = LocalContext.current
    val label = context.getString(labelRes)
    val iconRes = widgetShortcutIcons[labelRes] ?: R.drawable.ic_widget_continue
    if (compactHorizontal) {
        Column(
            modifier = modifier
                .cornerRadius(RavenWidgetTokens.InnerCornerRadius)
                .background(surfaceColor)
                .clickable(actionStartActivity(intent))
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = null,
                colorFilter = ColorFilter.tint(inkColor),
                modifier = GlanceModifier.size(RavenWidgetTokens.IconSize),
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = label,
                style = TextStyle(color = inkColor, fontSize = 12.sp),
                maxLines = 1,
            )
        }
    } else {
        Row(
            modifier = modifier
                .cornerRadius(RavenWidgetTokens.InnerCornerRadius)
                .background(surfaceColor)
                .clickable(actionStartActivity(intent))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(iconRes),
                contentDescription = null,
                colorFilter = ColorFilter.tint(inkColor),
                modifier = GlanceModifier.size(RavenWidgetTokens.IconSize),
            )
            Spacer(modifier = GlanceModifier.width(8.dp))
            Text(
                text = label,
                style = TextStyle(color = inkColor, fontSize = 14.sp),
                maxLines = 1,
            )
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
