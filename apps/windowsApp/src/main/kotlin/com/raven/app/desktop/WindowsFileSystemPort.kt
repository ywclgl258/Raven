package com.raven.app.desktop

import com.raven.app.shared.bridge.port.FileSystemPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Windows Desktop implementation of [FileSystemPort] using AWT native file dialogs,
 * NIO byte I/O, and `explorer.exe /select` reveal.
 */
class WindowsFileSystemPort(
    private val ownerFrameProvider: () -> Frame? = { null },
) : FileSystemPort {
    override suspend fun pickOpenFile(title: String, extensions: List<String>): String? =
        withContext(Dispatchers.IO) {
            val normalized = extensions.map { it.trimStart('.').lowercase() }.filter { it.isNotEmpty() }.toSet()
            val dialog = FileDialog(ownerFrameProvider(), title, FileDialog.LOAD).apply {
                if (normalized.isNotEmpty()) {
                    setFilenameFilter { _, name ->
                        val ext = name.substringAfterLast('.', "").lowercase()
                        ext in normalized
                    }
                }
                isVisible = true
            }
            val dir = dialog.directory
            val file = dialog.file
            if (dir != null && file != null) File(dir, file).absolutePath else null
        }

    override suspend fun pickSaveFile(title: String, suggestedName: String, extension: String): String? =
        withContext(Dispatchers.IO) {
            val ext = extension.trimStart('.')
            val dialog = FileDialog(ownerFrameProvider(), title, FileDialog.SAVE).apply {
                file = if (suggestedName.endsWith(".$ext", ignoreCase = true) || ext.isEmpty()) {
                    suggestedName
                } else {
                    "$suggestedName.$ext"
                }
                isVisible = true
            }
            val dir = dialog.directory
            val file = dialog.file
            if (dir != null && file != null) File(dir, file).absolutePath else null
        }

    override suspend fun readBytes(path: String): ByteArray =
        withContext(Dispatchers.IO) { Files.readAllBytes(Path.of(path)) }

    override suspend fun writeBytes(path: String, bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            val target = Path.of(path)
            target.parent?.let { Files.createDirectories(it) }
            Files.write(target, bytes)
        }
    }

    override fun revealInFileManager(path: String): Boolean {
        val file = File(path)
        if (!file.exists()) return false
        return runCatching {
            if (file.isDirectory) {
                ProcessBuilder("explorer.exe", file.absolutePath).start()
            } else {
                ProcessBuilder("explorer.exe", "/select,${file.absolutePath}").start()
            }
            true
        }.getOrDefault(false)
    }
}
