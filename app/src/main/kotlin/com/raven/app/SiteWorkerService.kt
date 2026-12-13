package com.raven.app

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import androidx.annotation.RequiresApi
import com.raven.app.core.sitespi.SiteWire
import dalvik.system.InMemoryDexClassLoader
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer

/** One isolated process per invocation. The binder carries only the socket descriptor. */
@RequiresApi(29)
class SiteWorkerService : Service() {
    override fun onBind(intent: Intent): IBinder {
        check(Process.isIsolated())
        return object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags)
                requireNotNull(data.readFileDescriptor()).use(::execute)
                return true
            }
        }
    }

    private fun execute(socket: ParcelFileDescriptor) {
        val input = DataInputStream(FileInputStream(socket.fileDescriptor).buffered())
        val output = DataOutputStream(FileOutputStream(socket.fileDescriptor).buffered())
        val wire = SiteWire(input, output)
        try {
            val buffers = arrayOf(
                ByteBuffer.wrap(wire.readBytes(SiteWire.MAX_WORKER)),
                ByteBuffer.wrap(wire.readBytes(SiteWire.MAX_SITE)),
            )
            val loader = InMemoryDexClassLoader(buffers, ClassLoader.getSystemClassLoader().parent)
            val worker = loader.loadClass("com.raven.app.tools.sitecanary.SiteWorker")
            check(worker.classLoader === loader)
            worker.getMethod("run", DataInputStream::class.java, DataOutputStream::class.java)
                .invoke(null, input, output)
        } catch (failure: Exception) {
            // Disconnect the caller on malformed input. Never log URLs, payload or plugin messages.
            android.util.Log.w("SiteWorker", "Worker failed (${(failure.cause ?: failure).javaClass.simpleName})")
        }
    }
}
