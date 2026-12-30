package com.raven.app.shared.bridge.port

/**
 * Platform-agnostic file picking, raw I/O, and file-manager reveal port implemented by
 * Android (`SAF` / `FileProvider`) and Windows Desktop (`Win32` / `java.awt.Desktop`).
 */
interface FileSystemPort {
    suspend fun pickLocalBook(folder: Boolean): String?
    suspend fun pickOpenFile(title: String, extensions: List<String>): String?
    suspend fun pickSaveFile(title: String, suggestedName: String, extension: String): String?
    suspend fun readBytes(path: String): ByteArray
    suspend fun writeBytes(path: String, bytes: ByteArray)
    fun revealInFileManager(path: String): Boolean
}
