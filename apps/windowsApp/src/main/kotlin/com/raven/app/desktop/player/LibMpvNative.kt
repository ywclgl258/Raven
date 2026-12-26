package com.raven.app.desktop.player

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File

/**
 * Minimal JNA binding to the `libmpv` (`mpv-2.dll`) C client API.
 */
interface LibMpvLibrary : Library {
    fun mpv_client_api_version(): Long
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_terminate_destroy(ctx: Pointer)
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_free(data: Pointer)
}

/** Backend abstraction allowing deterministic unit testing without `mpv-2.dll` installed. */
interface MpvBackend : AutoCloseable {
    val nativeLoaded: Boolean
    fun setOption(name: String, value: String)
    fun setProperty(name: String, value: String)
    fun getProperty(name: String): String?
    fun command(vararg args: String)
}

internal class JnaMpvBackend(
    private val lib: LibMpvLibrary,
    private val handle: Pointer,
) : MpvBackend {
    override val nativeLoaded: Boolean = true

    override fun setOption(name: String, value: String) {
        lib.mpv_set_option_string(handle, name, value)
    }

    override fun setProperty(name: String, value: String) {
        lib.mpv_set_property_string(handle, name, value)
    }

    override fun getProperty(name: String): String? {
        val ptr = lib.mpv_get_property_string(handle, name) ?: return null
        return try {
            ptr.getString(0)
        } finally {
            lib.mpv_free(ptr)
        }
    }

    override fun command(vararg args: String) {
        val terminated = arrayOfNulls<String>(args.size + 1)
        args.forEachIndexed { idx, value -> terminated[idx] = value }
        terminated[args.size] = null
        lib.mpv_command(handle, terminated)
    }

    override fun close() {
        lib.mpv_terminate_destroy(handle)
    }
}

/** Safe fallback backend used in dev/CI environments without `mpv-2.dll`. */
class HeadlessMpvBackend : MpvBackend {
    override val nativeLoaded: Boolean = false
    private val properties = LinkedHashMap<String, String>()

    override fun setOption(name: String, value: String) {
        properties[name] = value
    }

    override fun setProperty(name: String, value: String) {
        properties[name] = value
    }

    override fun getProperty(name: String): String? = properties[name]

    override fun command(vararg args: String) = Unit

    override fun close() = properties.clear()
}

/** Resolves `mpv-2.dll` / `libmpv-2.dll` via JNA or falls back cleanly to [HeadlessMpvBackend]. */
object LibMpvLoader {
    private val candidateNames = listOf("mpv-2", "libmpv-2", "mpv")

    fun defaultSearchDirs(): List<File> = listOf(
        File("."),
        File("native/desktop"),
        File("shared/core-bridge/build/native/desktop/win32-x86-64"),
    )

    fun openOrFallback(searchDirs: List<File> = defaultSearchDirs()): MpvBackend {
        for (dir in searchDirs) {
            for (name in candidateNames) {
                val dll = File(dir, "$name.dll")
                if (!dll.isFile) continue
                val loaded = tryCreate(dll.absolutePath)
                if (loaded != null) return loaded
            }
        }
        for (name in candidateNames) {
            val loaded = tryCreate(name)
            if (loaded != null) return loaded
        }
        return HeadlessMpvBackend()
    }

    private fun tryCreate(libraryPath: String): MpvBackend? = runCatching {
        val lib = Native.load(libraryPath, LibMpvLibrary::class.java)
        val handle = lib.mpv_create() ?: return null
        val backend = JnaMpvBackend(lib, handle)
        val rc = lib.mpv_initialize(handle)
        if (rc < 0) {
            backend.close()
            null
        } else {
            backend
        }
    }.getOrNull()
}
