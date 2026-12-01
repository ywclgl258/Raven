package com.raven.app

import com.raven.app.feature.library.resolveWatchMediaKind
import com.raven.app.core.sitespi.SiteRegistry
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.database.domain.CompletionPolicy
import com.raven.app.core.database.repository.HistoryRepository
import com.raven.app.core.model.ReadingProgress
import com.raven.app.core.model.WatchProgress
import com.raven.app.core.model.workId
import com.raven.app.feature.settings.LauncherAppearance
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

internal enum class LauncherShortcut(path: String) {
    SEARCH("search"),
    DOWNLOADS("downloads"),
    INCOGNITO("incognito"),
    CONTINUE_LATEST("latest");

    val uri: Uri = Uri.parse("raven://shortcut/$path")

    companion object {
        // Android launches shortcuts as this app. The private alias keeps the same actions
        // inaccessible to external intents sent directly to the exported launcher activity.
        fun fromIntent(intent: Intent): LauncherShortcut? {
            if (intent.action != Intent.ACTION_VIEW || intent.component?.className != SHORTCUT_ENTRY_CLASS) return null
            return entries.firstOrNull { it.uri == intent.data }
        }
    }
}

internal sealed interface ShortcutHistoryTarget {
    data class Audio(val progress: WatchProgress) : ShortcutHistoryTarget
    data class Video(val progress: WatchProgress) : ShortcutHistoryTarget
    data class Gallery(val progress: ReadingProgress) : ShortcutHistoryTarget
}

internal fun HistoryRepository.observeShortcutHistory(siteRegistry: SiteRegistry): Flow<ShortcutHistoryTarget?> =
    combine(observeWatchProgress(includeUnlocked = false), observeReadingProgress(includeUnlocked = false)) { watchHistory, readingHistory ->
        selectShortcutHistory(watchHistory, readingHistory, siteRegistry)
    }

internal fun selectShortcutHistory(
    watchHistory: List<WatchProgress>,
    readingHistory: List<ReadingProgress>,
    siteRegistry: SiteRegistry,
): ShortcutHistoryTarget? {
    val watch = watchHistory.firstOrNull(CompletionPolicy::isWatchResumable)
    val gallery = readingHistory.firstOrNull {
        it.currentPage > 0 && (!it.completed || it.seriesId != null || it.workId != it.mediaId)
    }
    return when {
        watch != null && (gallery == null || watch.updatedAt >= gallery.updatedAt) ->
            if (siteRegistry.resolveWatchMediaKind(watch.siteId, watch.quality).isAudio) ShortcutHistoryTarget.Audio(watch)
            else ShortcutHistoryTarget.Video(watch)
        gallery != null -> ShortcutHistoryTarget.Gallery(gallery)
        else -> null
    }
}

internal suspend fun observeLauncherShortcuts(context: Context, appearance: LauncherAppearance) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return
    appearance.activeAlias.collect { alias ->
        try {
            updateHistoryShortcut(context, manager, alias)
        } catch (error: IllegalArgumentException) {
            RavenLog.w("RavenShortcuts", "Launcher could not publish history shortcut", error)
        } catch (error: IllegalStateException) {
            RavenLog.w("RavenShortcuts", "Launcher could not update history shortcut", error)
        }
    }
}

@RequiresApi(Build.VERSION_CODES.N_MR1)
private fun updateHistoryShortcut(context: Context, manager: ShortcutManager, alias: LauncherAppearance.Alias) {
    if (alias != LauncherAppearance.Alias.DEFAULT) {
        manager.removeDynamicShortcuts(listOf(HISTORY_SHORTCUT_ID))
        return
    }
    val component = alias.component(context.packageName)
    val label = context.getString(R.string.shortcut_continue_history)
    val existing = manager.dynamicShortcuts.firstOrNull { it.id == HISTORY_SHORTCUT_ID }
    if (existing?.activity == component && existing.shortLabel.toString() == label) return
    // The label and intent stay generic even while private material is visible inside Raven.
    val intent = Intent(Intent.ACTION_VIEW, LauncherShortcut.CONTINUE_LATEST.uri)
        .setClassName(context.packageName, SHORTCUT_ENTRY_CLASS)
    val shortcut = ShortcutInfo.Builder(context, HISTORY_SHORTCUT_ID)
        .setActivity(component)
        .setShortLabel(label)
        .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_continue))
        .setIntent(intent)
        .build()
    if (!manager.addDynamicShortcuts(listOf(shortcut)) && existing != null) {
        // Removed shortcuts stop appearing in the launcher even if publishing is rate limited.
        manager.removeDynamicShortcuts(listOf(HISTORY_SHORTCUT_ID))
    }
}

private const val HISTORY_SHORTCUT_ID = "continue_latest"
private const val SHORTCUT_ENTRY_CLASS = "com.raven.app.LauncherShortcutEntry"
