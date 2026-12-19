package com.raven.app.desktop

import com.raven.app.shared.bridge.FavoriteRecordModel
import com.raven.app.shared.bridge.RavenCoreBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Window
import java.awt.datatransfer.DataFlavor
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDropEvent
import java.awt.event.KeyEvent
import java.io.File
import java.util.Locale

enum class DroppedMediaKind {
    CBZ_ARCHIVE,
    VIDEO_FILE,
}

data class DroppedMediaCandidate(
    val path: String,
    val name: String,
    val kind: DroppedMediaKind,
)

data class DropImportSummary(
    val importedCount: Int,
    val skippedCount: Int,
    val errors: List<String>,
)

private val CBZ_EXTENSIONS = setOf("cbz", "zip")
private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v")

/** Filters dropped filesystem entries to supported local CBZ archives and video files. */
fun classifyDroppedFiles(files: List<File>): List<DroppedMediaCandidate> =
    files.mapNotNull { file ->
        if (!file.isFile) return@mapNotNull null
        val ext = file.extension.lowercase(Locale.ROOT)
        val kind = when (ext) {
            in CBZ_EXTENSIONS -> DroppedMediaKind.CBZ_ARCHIVE
            in VIDEO_EXTENSIONS -> DroppedMediaKind.VIDEO_FILE
            else -> return@mapNotNull null
        }
        DroppedMediaCandidate(path = file.absolutePath, name = file.name, kind = kind)
    }

/** Validates dropped CBZ archives via Rust `inspectCbzFile` and imports entries into `local` site. */
suspend fun importDroppedFiles(
    candidates: List<DroppedMediaCandidate>,
    bridge: RavenCoreBridge,
    nowMs: () -> Long = { System.currentTimeMillis() },
): DropImportSummary = withContext(Dispatchers.IO) {
    var imported = 0
    var skipped = 0
    val errors = mutableListOf<String>()
    for (candidate in candidates) {
        try {
            val (kind, targetId, extra) = when (candidate.kind) {
                DroppedMediaKind.CBZ_ARCHIVE -> {
                    val info = bridge.inspectCbzFile(candidate.path)
                    Triple(
                        "comic",
                        "cbz:${info.bookSha256.take(16)}",
                        """{"pages":${info.pageCount},"bytes":${info.totalBytes}}""",
                    )
                }
                DroppedMediaKind.VIDEO_FILE -> {
                    Triple("video", "vid:${candidate.name.hashCode().toUInt()}", "{}")
                }
            }
            bridge.upsertFavorite(
                FavoriteRecordModel(
                    siteId = "local",
                    kind = kind,
                    targetId = targetId,
                    title = candidate.name,
                    url = candidate.path,
                    addedAt = nowMs(),
                    extra = extra,
                ),
            )
            imported++
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            skipped++
            errors += "${candidate.name}: ${e.message ?: "导入失败"}"
        }
    }
    DropImportSummary(importedCount = imported, skippedCount = skipped, errors = errors)
}

/** Attaches an AWT file drag-and-drop listener onto the Compose Desktop window. */
fun installWindowDropTarget(
    window: Window,
    onFilesDropped: (List<File>) -> Unit,
) {
    window.dropTarget = object : DropTarget() {
        override fun drop(event: DropTargetDropEvent) {
            try {
                event.acceptDrop(DnDConstants.ACTION_COPY)
                val transferable = event.transferable
                if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                    @Suppress("UNCHECKED_CAST")
                    val files = transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>
                    if (!files.isNullOrEmpty()) onFilesDropped(files)
                }
                event.dropComplete(true)
            } catch (_: Exception) {
                event.dropComplete(false)
            }
        }
    }
}

/** Desktop-wide keyboard shortcut actions for Raven Windows MVP. */
enum class DesktopShortcutAction {
    TAB_BROWSE,
    TAB_LIBRARY,
    TAB_DOWNLOADS,
    TAB_SETTINGS,
    TOGGLE_BOSS_KEY,
    TOGGLE_FULLSCREEN,
}

/** Maps Windows desktop shortcut chords (`Ctrl+1..4`, `Ctrl+Shift+B`, `Alt+B`, `F11`). */
fun resolveDesktopShortcut(
    ctrl: Boolean,
    shift: Boolean,
    alt: Boolean,
    keyCode: Int,
): DesktopShortcutAction? = when {
    keyCode == KeyEvent.VK_F11 -> DesktopShortcutAction.TOGGLE_FULLSCREEN
    (ctrl && shift && keyCode == KeyEvent.VK_B) || (alt && !ctrl && keyCode == KeyEvent.VK_B) ->
        DesktopShortcutAction.TOGGLE_BOSS_KEY
    ctrl && !alt && !shift && keyCode == KeyEvent.VK_1 -> DesktopShortcutAction.TAB_BROWSE
    ctrl && !alt && !shift && keyCode == KeyEvent.VK_2 -> DesktopShortcutAction.TAB_LIBRARY
    ctrl && !alt && !shift && keyCode == KeyEvent.VK_3 -> DesktopShortcutAction.TAB_DOWNLOADS
    ctrl && !alt && !shift && keyCode == KeyEvent.VK_4 -> DesktopShortcutAction.TAB_SETTINGS
    else -> null
}

/** Tracks Boss Key privacy veil state and coordinates optional window minimization. */
class BossKeyController(
    private val onMinimizeChanged: (Boolean) -> Unit = {},
) {
    var locked: Boolean = false
        private set

    fun toggle(): Boolean {
        locked = !locked
        onMinimizeChanged(locked)
        return locked
    }

    fun unlock() {
        if (locked) {
            locked = false
            onMinimizeChanged(false)
        }
    }
}
