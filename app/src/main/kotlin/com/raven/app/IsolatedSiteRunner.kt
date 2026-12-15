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
import com.raven.app.core.model.SiteException
import com.raven.app.core.sitespi.HttpClientAdapter
import com.raven.app.core.sitespi.PublicVideoIndex
import com.raven.app.core.sitespi.SiteHttpMethod
import com.raven.app.core.sitespi.SiteSessionStore
import com.raven.app.core.sitespi.SiteWire
import com.raven.app.core.sitespi.SiteWireOutcome
import com.raven.app.core.sitespi.WorkDeclaration
import com.raven.app.core.sitespi.WorkerSession
import com.raven.app.feature.settings.SiteCodeBundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

@RequiresApi(29)
internal class IsolatedSiteRunner(
    private val context: Context,
    private val http: HttpClientAdapter,
    private val sessions: SiteSessionStore? = null,
) {
    private val slots = Semaphore(2)

    suspend fun call(
        site: SiteDescriptor,
        bundle: SiteCodeBundle,
        operation: String,
        payload: String,
        login: SiteLoginInput? = null,
        index: PublicVideoIndex? = null,
    ): String {
        require((operation == "login") == (login != null) && (!bundle.ownsOrigins || login == null))
        val workerOperation = if (operation == "inspect" && bundle.ownsOrigins) "inspect-public" else operation
        val account = sessions?.takeIf { site.id.isLive && operation != "inspect" && !bundle.ownsOrigins }
        val epoch = account?.authEpoch(site.id)
        val session = WorkerSession(
            if (login == null && !account?.getBearerToken(site.id).isNullOrBlank()) UUID.randomUUID().toString() else null,
        )
        val policy = SiteCallPolicy(site, epoch, login, session.tokenHandle, bundle.ownsOrigins, operation, index, payload)
        val result = slots.withPermit {
            withTimeoutOrNull(policy.timeoutMs) {
                withWorker { socket -> exchange(socket, site, bundle, workerOperation, payload, policy, session) }
            } ?: throw IOException("Isolated worker timed out")
        }
        if (epoch != account?.authEpoch(site.id)) throw SiteException.Cancelled(siteId = site.id)
        return result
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
        policy: SiteCallPolicy,
        session: WorkerSession,
    ): String {
        val input = DataInputStream(FileInputStream(socket.fileDescriptor).buffered())
        val output = DataOutputStream(FileOutputStream(socket.fileDescriptor).buffered())
        val wire = SiteWire(input, output)
        wire.writeBytes(bundle.worker, SiteWire.MAX_WORKER)
        wire.writeBytes(bundle.site, SiteWire.MAX_SITE)
        output.writeUTF(bundle.entry)
        output.writeUTF(site.id.value)
        wire.start(operation, payload, session)
        val login = operation == "login"
        val interaction = operation == WorkDeclaration.INTERACT
        val submitted = mutableSetOf<String>()
        var authorized = false
        var budget = 12 * 1024 * 1024
        val requestLimit = if (site.id.isLive && operation in setOf("home", "feed", "search")) 24 else 12
        repeat(requestLimit + 1) { count ->
            val kind = input.readUTF()
            SiteWireOutcome.errorFor(kind, site.id, operation)?.let { throw it }
            if (SiteWireOutcome.isFailure(kind, operation)) policy.networkFailure?.let { throw it }
            if (kind == SiteWireOutcome.RESULT) {
                require(!(login || interaction) || authorized)
                return wire.readBytes(SiteWire.MAX_RESULT).decodeToString(throwOnInvalidSequence = true)
            }
            require(kind == "http" && !operation.startsWith("inspect") && count < requestLimit && budget > 0)
            val request = policy.authorize(wire.request())
            val submit = (login || interaction) && request.method == SiteHttpMethod.POST
            if (interaction && submit) require(submitted.isEmpty())
            if (submit) require(!authorized && submitted.add(request.url))
            val response = policy.execute(http, request)
            require(response.finalUrl == request.url && response.body.size <= budget)
            if (submit && response.code in 200..(if (interaction) 299 else 399)) authorized = true
            val headers = response.headers.filterKeys { name ->
                name.lowercase() in RESPONSE_HEADERS || login && name.equals("Set-Cookie", true)
            }
            wire.respond(response.copy(headers = headers), request)
            budget -= response.body.size
        }
        error("Worker exceeded request budget")
    }

    private companion object {
        val RESPONSE_HEADERS = setOf("content-type", "content-range", "retry-after", "date", "cf-mitigated")
    }
}
