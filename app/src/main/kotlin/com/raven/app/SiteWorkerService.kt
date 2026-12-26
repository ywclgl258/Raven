package com.raven.app

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.RequiresApi
import com.raven.app.core.common.WorkerInterpreter
import com.raven.app.core.sitespi.SiteWire
import java.util.function.BiFunction
import dalvik.system.InMemoryDexClassLoader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.nio.ByteBuffer

/**
 * Isolated worker process hosting a single verified `(worker.dex, site.dex)` bundle.
 * Cold transaction initializes the immutable in-memory classloader once; warm transactions
 * reuse that classloader for read-only calls until the host unbinds this service.
 */
@RequiresApi(29)
class SiteWorkerService : Service() {
    private val executionLock = Any()
    private var loadedRunMethod: Method? = null

    override fun onBind(intent: Intent): IBinder {
        check(Process.isIsolated())
        return object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = when (code) {
                CODE_COLD_EXECUTE -> {
                    requireNotNull(data.readFileDescriptor()).use { execute(it, warm = false) }
                    true
                }
                CODE_WARM_EXECUTE -> {
                    requireNotNull(data.readFileDescriptor()).use { execute(it, warm = true) }
                    true
                }
                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    private fun execute(socket: ParcelFileDescriptor, warm: Boolean): Unit = synchronized(executionLock) {
        val input = DataInputStream(FileInputStream(socket.fileDescriptor).buffered())
        val output = DataOutputStream(FileOutputStream(socket.fileDescriptor).buffered())
        try {
            val runMethod = if (warm) {
                checkNotNull(loadedRunMethod) { "Warm transaction before cold init" }
            } else {
                check(loadedRunMethod == null) { "Isolated worker already initialized" }
                val wire = SiteWire(input, output)
                val buffers = arrayOf(
                    ByteBuffer.wrap(wire.readBytes(SiteWire.MAX_WORKER)),
                    ByteBuffer.wrap(wire.readBytes(SiteWire.MAX_SITE)),
                )
                val loader = InMemoryDexClassLoader(buffers, ClassLoader.getSystemClassLoader().parent)
                val worker = loader.loadClass("com.raven.app.tools.sitecanary.SiteWorker")
                check(worker.classLoader === loader)
                installParser(loader)
                worker.getMethod("run", DataInputStream::class.java, DataOutputStream::class.java)
                    .also { loadedRunMethod = it }
            }
            runMethod.invoke(null, input, output)
        } catch (failure: Exception) {
            // Disconnect the caller on malformed input. Never log URLs, payload or plugin messages.
            android.util.Log.w("SiteWorker", "Worker failed (${(failure.cause ?: failure).javaClass.simpleName})")
        }
    }

    private fun installParser(loader: ClassLoader) {
        val module = try {
            loader.loadClass("com.raven.app.tools.sitecanary.SiteModule")
        } catch (_: ClassNotFoundException) {
            // Older dual-signed snapshots contain a plain DEX with no portable parser.
            return
        }
        check(module.classLoader === loader)
        val parser by lazy { WorkerInterpreter.open(module.getMethod("bytes").invoke(null) as ByteArray) }
        val callback = BiFunction<ByteArray, LongArray, ByteArray?> { input, args -> parser.apply(input, args) }
        val bridge = loader.loadClass("com.raven.app.core.common.RustParsers")
        check(bridge.classLoader === loader)
        bridge.getMethod("bindWorkerParser", BiFunction::class.java).invoke(null, callback)
    }

    internal companion object {
        const val CODE_COLD_EXECUTE: Int = IBinder.FIRST_CALL_TRANSACTION
        const val CODE_WARM_EXECUTE: Int = IBinder.FIRST_CALL_TRANSACTION + 1
    }
}
