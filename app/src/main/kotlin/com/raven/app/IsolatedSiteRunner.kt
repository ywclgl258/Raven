package com.raven.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.feature.settings.SiteCodeBundle
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

@RequiresApi(29)
internal class IsolatedSiteRunner(private val context: Context, private val http: HttpClientAdapter) {
    private val slots = Semaphore(2)

    suspend fun call(site: SiteDescriptor, bundle: SiteCodeBundle, operation: String, payload: String): String =
        slots.withPermit {
            withTimeoutOrNull(20_000) {
                withWorker { socket -> exchange(socket, site, bundle, operation, payload) }
            } ?: throw IOException("Isolated worker timed out")
        }

    private suspend fun withWorker(block: suspend (ParcelFileDescriptor) -> String): String {
        val ready = CompletableDeferred<IBinder>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                ready.complete(service)
            }
            override fun onServiceDisconnected(name: ComponentName) {
                ready.completeExceptionally(IOException("Isolated worker lost"))
            }
            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
            override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
        }
        val intent = Intent(context, SiteWorkerService::class.java)
        val instance = UUID.randomUUID().toString().replace("-", "")
        check(context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, instance, context.mainExecutor, connection))
        try {
            val binder = ready.await()
            val (local, remote) = ParcelFileDescriptor.createSocketPair()
            return local.use {
                remote.use { handOff(binder, it) }
                coroutineScope {
                    val task = async(Dispatchers.IO) { block(local) }
                    try {
                        task.await()
                    } finally {
                        // Wake a blocked read/write even if the worker stops responding.
                        shutdown(local)
                    }
                }
            }
        } finally {
            context.unbindService(connection)
        }
    }

    private fun handOff(binder: IBinder, socket: ParcelFileDescriptor) {
        val parcel = Parcel.obtain()
        try {
            parcel.writeFileDescriptor(socket.fileDescriptor)
            check(binder.transact(IBinder.FIRST_CALL_TRANSACTION, parcel, null, IBinder.FLAG_ONEWAY))
        } finally {
            parcel.recycle()
        }
    }

    private fun shutdown(socket: ParcelFileDescriptor) {
        try {
            Os.shutdown(socket.fileDescriptor, OsConstants.SHUT_RDWR)
        } catch (error: ErrnoException) {
            RavenLog.i("SiteWorker", "Socket closed (${error.errno})")
        }
    }

    private suspend fun exchange(
        socket: ParcelFileDescriptor,
        site: SiteDescriptor,
        bundle: SiteCodeBundle,
        operation: String,
        payload: String,
    ): String {
        val input = DataInputStream(FileInputStream(socket.fileDescriptor).buffered())
        val output = DataOutputStream(FileOutputStream(socket.fileDescriptor).buffered())
        val wire = SiteWire(input, output)
        wire.writeBytes(bundle.worker, SiteWire.MAX_WORKER)
        wire.writeBytes(bundle.site, SiteWire.MAX_SITE)
        wire.send(bundle.entry, site.id.value)
        wire.send(operation, payload)
        var budget = 12 * 1024 * 1024
        repeat(13) { count ->
            val kind = input.readUTF()
            if (kind == "result") return wire.readBytes(SiteWire.MAX_RESULT).decodeToString(throwOnInvalidSequence = true)
            require(operation != "inspect" && count < 12 && budget > 0)
            val request = publicSiteRequest(site, kind, input.readUTF())
            val response = http.execute(request)
            require(response.code == 200 && response.finalUrl == request.url)
            wire.writeBytes(response.body, minOf(budget, SiteWire.MAX_BODY))
            output.flush()
            budget -= response.body.size
        }
        error("Worker exceeded request budget")
    }
}
