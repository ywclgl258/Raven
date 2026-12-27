package com.raven.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import com.raven.app.core.common.log.RavenLog
import com.raven.app.core.model.SiteDescriptor
import com.raven.app.core.model.SiteException
import com.raven.app.core.model.SiteId
import com.raven.app.core.sitespi.AccountReadMenu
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal data class WarmWorkerKey(
    val siteId: SiteId,
    val bundleFingerprint: String,
    val authEpoch: Long?,
)

private val ONE_SHOT_OPERATIONS = setOf(
    "inspect",
    "inspect-public",
    "login",
    WorkDeclaration.INTERACT,
)

internal fun isWarmReusableOperation(operation: String): Boolean =
    operation !in ONE_SHOT_OPERATIONS

private val bundleFingerprintCache = WeakHashMap<SiteCodeBundle, String>()

internal fun bundleFingerprint(bundle: SiteCodeBundle): String = synchronized(bundleFingerprintCache) {
    bundleFingerprintCache.getOrPut(bundle) {
        val digest = MessageDigest.getInstance("SHA-256")
        val entryBytes = bundle.entry.encodeToByteArray()
        digest.update(
            ByteBuffer.allocate(9)
                .putInt(entryBytes.size)
                .put(if (bundle.ownsOrigins) 1.toByte() else 0.toByte())
                .putInt(bundle.worker.size)
                .array(),
        )
        digest.update(entryBytes)
        digest.update(bundle.worker)
        digest.update(ByteBuffer.allocate(4).putInt(bundle.site.size).array())
        digest.update(bundle.site)
        digest.digest().joinToString("") { "%02x".format(it) }
    }
}

internal class WarmWorkerPool<K : Any, W : Any>(
    private val maxIdleWorkers: Int = MAX_WARM_WORKERS,
    private val idleTimeoutMs: Long = WARM_IDLE_TIMEOUT_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val isAlive: (W) -> Boolean,
    private val isKeyValid: (K) -> Boolean = { true },
    private val onDestroy: (W) -> Unit,
) {
    private class IdleEntry<K : Any, W : Any>(
        val key: K,
        val worker: W,
        val idleSinceMs: Long,
    )

    private val lock = Any()
    private val idleEntries = ArrayDeque<IdleEntry<K, W>>()
    private var closed = false

    fun checkout(key: K): W? {
        val evicted = mutableListOf<W>()
        var matched: W? = null
        synchronized(lock) {
            if (!closed) {
                collectEvictionsLocked(clockMs(), evicted)
                val index = idleEntries.indexOfLast { it.key == key }
                if (index >= 0) {
                    matched = idleEntries.removeAt(index).worker
                }
            }
        }
        evicted.forEach(onDestroy)
        val candidate = matched ?: return null
        return if (isAlive(candidate)) {
            candidate
        } else {
            onDestroy(candidate)
            null
        }
    }

    fun checkin(key: K, worker: W): Long? {
        if (maxIdleWorkers <= 0 || !isKeyValid(key) || !isAlive(worker)) {
            onDestroy(worker)
            return sweepExpired()
        }
        val evicted = mutableListOf<W>()
        var nextDelayMs: Long? = null
        var rejected = false
        synchronized(lock) {
            if (closed) {
                rejected = true
            } else {
                val now = clockMs()
                collectEvictionsLocked(now, evicted)
                val existingIndex = idleEntries.indexOfFirst { it.key == key }
                if (existingIndex >= 0) {
                    evicted += idleEntries.removeAt(existingIndex).worker
                }
                while (idleEntries.size >= maxIdleWorkers) {
                    evicted += idleEntries.removeFirst().worker
                }
                idleEntries.addLast(IdleEntry(key, worker, now))
                nextDelayMs = nextExpiryDelayLocked(now)
            }
        }
        if (rejected) onDestroy(worker)
        evicted.forEach(onDestroy)
        return nextDelayMs
    }

    fun evictWorker(worker: W): Boolean {
        var removed = false
        synchronized(lock) {
            val index = idleEntries.indexOfFirst { it.worker === worker }
            if (index >= 0) {
                idleEntries.removeAt(index)
                removed = true
            }
        }
        if (removed) onDestroy(worker)
        return removed
    }

    fun sweepExpired(): Long? {
        val evicted = mutableListOf<W>()
        val nextDelayMs = synchronized(lock) {
            val now = clockMs()
            collectEvictionsLocked(now, evicted)
            nextExpiryDelayLocked(now)
        }
        evicted.forEach(onDestroy)
        return nextDelayMs
    }

    fun idleCount(): Int = synchronized(lock) { idleEntries.size }

    fun close() {
        val evicted = mutableListOf<W>()
        synchronized(lock) {
            closed = true
            while (idleEntries.isNotEmpty()) {
                evicted += idleEntries.removeFirst().worker
            }
        }
        evicted.forEach(onDestroy)
    }

    private fun collectEvictionsLocked(now: Long, evicted: MutableList<W>) {
        val iterator = idleEntries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val expired = now - entry.idleSinceMs >= idleTimeoutMs
            if (expired || !isKeyValid(entry.key) || !isAlive(entry.worker)) {
                iterator.remove()
                evicted += entry.worker
            }
        }
    }

    private fun nextExpiryDelayLocked(now: Long): Long? =
        idleEntries.minOfOrNull { (it.idleSinceMs + idleTimeoutMs - now).coerceAtLeast(1L) }

    internal companion object {
        const val MAX_WARM_WORKERS: Int = 2
        const val WARM_IDLE_TIMEOUT_MS: Long = 45_000L
    }
}

@RequiresApi(29)
internal class IsolatedSiteRunner(
    private val context: Context,
    private val http: HttpClientAdapter,
    private val sessions: SiteSessionStore? = null,
) : Closeable {
    private class WorkerExchangeSpec(
        val site: SiteDescriptor,
        val bundle: SiteCodeBundle,
        val operation: String,
        val payload: String,
        val policy: SiteCallPolicy,
        val session: WorkerSession,
    )

    private inner class BoundWorker {
        val ready = CompletableDeferred<IBinder>()
        @Volatile var connectedBinder: IBinder? = null
        private val disconnected = AtomicBoolean(false)
        private val unbound = AtomicBoolean(false)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (unbound.get()) {
                    destroy()
                    ready.completeExceptionally(IOException("Isolated worker closed"))
                    return
                }
                connectedBinder = service
                ready.complete(service)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                disconnected.set(true)
                ready.completeExceptionally(IOException("Isolated worker lost"))
                warmPool.evictWorker(this@BoundWorker)
            }

            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
            override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
        }

        fun isAlive(): Boolean {
            val binder = connectedBinder ?: return false
            return !disconnected.get() && !unbound.get() && binder.isBinderAlive && binder.pingBinder()
        }

        fun destroy() {
            disconnected.set(true)
            if (unbound.compareAndSet(false, true)) {
                try {
                    context.unbindService(connection)
                } catch (error: IllegalArgumentException) {
                    RavenLog.i("SiteWorker", "Worker already unbound (${error.javaClass.simpleName})")
                }
            }
        }
    }

    private val slots = Semaphore(2)
    private val sweepScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sweepLock = Any()
    private var sweepJob: Job? = null

    private val warmPool = WarmWorkerPool<WarmWorkerKey, BoundWorker>(
        isAlive = { it.isAlive() },
        isKeyValid = { key -> key.authEpoch == null || sessions?.authEpoch(key.siteId) == key.authEpoch },
        onDestroy = { it.destroy() },
    )

    suspend fun accountMenu(site: SiteDescriptor, bundle: SiteCodeBundle): AccountReadMenu? {
        val reply = call(site, bundle, "inspect", "account-menu-v1")
        if (!reply.startsWith("account-menu-v1\n")) return null // Legacy workers return the site descriptor.
        return kotlinx.serialization.json.Json.decodeFromString<AccountReadMenu?>(reply.substringAfter('\n'))
    }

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
        val spec = WorkerExchangeSpec(site, bundle, workerOperation, payload, policy, session)
        val result = slots.withPermit {
            withTimeoutOrNull(policy.timeoutMs) {
                executeCall(spec, epoch)
            } ?: throw IOException("Isolated worker timed out")
        }
        if (epoch != account?.authEpoch(site.id)) throw SiteException.Cancelled(siteId = site.id)
        return result
    }

    override fun close() {
        synchronized(sweepLock) {
            sweepJob?.cancel()
            sweepJob = null
        }
        sweepScope.cancel()
        warmPool.close()
    }

    private suspend fun executeCall(spec: WorkerExchangeSpec, epoch: Long?): String {
        if (!isWarmReusableOperation(spec.operation)) {
            val worker = bindWorker()
            try {
                return runOnWorker(worker, spec, warm = false)
                    ?: throw IOException("Isolated worker rejected transaction")
            } finally {
                worker.destroy()
            }
        }
        val key = WarmWorkerKey(spec.site.id, bundleFingerprint(spec.bundle), epoch)
        val warmWorker = warmPool.checkout(key)
        if (warmWorker != null) {
            var httpStarted = false
            var checkedIn = false
            try {
                val warmResult = runOnWorker(
                    worker = warmWorker,
                    spec = spec,
                    warm = true,
                    onFirstHttp = { httpStarted = true },
                )
                if (warmResult != null) {
                    checkedIn = true
                    scheduleSweep(warmPool.checkin(key, warmWorker))
                    return warmResult
                }
            } catch (error: IOException) {
                if (httpStarted || warmWorker.isAlive()) throw error
                RavenLog.i("SiteWorker", "Warm worker lost before request, retrying cold (${error.javaClass.simpleName})")
            } finally {
                if (!checkedIn) warmWorker.destroy()
            }
        }
        val coldWorker = bindWorker()
        var checkedIn = false
        try {
            val coldResult = runOnWorker(coldWorker, spec, warm = false)
                ?: throw IOException("Isolated worker rejected transaction")
            checkedIn = true
            scheduleSweep(warmPool.checkin(key, coldWorker))
            return coldResult
        } finally {
            if (!checkedIn) coldWorker.destroy()
        }
    }

    private fun bindWorker(): BoundWorker {
        val worker = BoundWorker()
        val intent = Intent(context, SiteWorkerService::class.java)
        val instance = UUID.randomUUID().toString().replace("-", "")
        check(context.bindIsolatedService(intent, Context.BIND_AUTO_CREATE, instance, context.mainExecutor, worker.connection))
        return worker
    }

    private suspend fun runOnWorker(
        worker: BoundWorker,
        spec: WorkerExchangeSpec,
        warm: Boolean,
        onFirstHttp: () -> Unit = {},
    ): String? {
        val binder = if (warm) {
            worker.connectedBinder?.takeIf { worker.isAlive() } ?: return null
        } else {
            worker.ready.await()
        }
        val (local, remote) = ParcelFileDescriptor.createSocketPair()
        return local.use {
            val transactionCode = if (warm) SiteWorkerService.CODE_WARM_EXECUTE else SiteWorkerService.CODE_COLD_EXECUTE
            val handedOff = remote.use { handOff(binder, it, transactionCode) }
            if (!handedOff) return@use null
            coroutineScope {
                val task = async(Dispatchers.IO) {
                    exchange(local, spec, warm = warm, onFirstHttp = onFirstHttp)
                }
                try {
                    task.await()
                } finally {
                    // Wake a blocked read/write even if the worker stops responding.
                    shutdown(local)
                }
            }
        }
    }

    private fun handOff(binder: IBinder, socket: ParcelFileDescriptor, transactionCode: Int): Boolean {
        val parcel = Parcel.obtain()
        return try {
            parcel.writeFileDescriptor(socket.fileDescriptor)
            binder.transact(transactionCode, parcel, null, IBinder.FLAG_ONEWAY)
        } catch (error: RemoteException) {
            RavenLog.i("SiteWorker", "Worker transaction failed (${error.javaClass.simpleName})")
            false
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
        spec: WorkerExchangeSpec,
        warm: Boolean,
        onFirstHttp: () -> Unit,
    ): String {
        val input = DataInputStream(FileInputStream(socket.fileDescriptor).buffered())
        val output = DataOutputStream(FileOutputStream(socket.fileDescriptor).buffered())
        val wire = SiteWire(input, output)
        if (!warm) {
            wire.writeBytes(spec.bundle.worker, SiteWire.MAX_WORKER)
            wire.writeBytes(spec.bundle.site, SiteWire.MAX_SITE)
        }
        output.writeUTF(spec.bundle.entry)
        output.writeUTF(spec.site.id.value)
        wire.start(spec.operation, spec.payload, spec.session)
        val login = spec.operation == "login"
        val interaction = spec.operation == WorkDeclaration.INTERACT
        val submitted = mutableSetOf<String>()
        var authorized = false
        var budget = 12 * 1024 * 1024
        val requestLimit = spec.policy.requestLimit
        repeat(requestLimit + 1) { count ->
            val kind = input.readUTF()
            SiteWireOutcome.errorFor(kind, spec.site.id, spec.operation)?.let { throw it }
            if (SiteWireOutcome.isFailure(kind, spec.operation)) spec.policy.networkFailure?.let { throw it }
            if (kind == SiteWireOutcome.RESULT) {
                require(!(login || interaction) || authorized)
                return wire.readBytes(SiteWire.MAX_RESULT).decodeToString(throwOnInvalidSequence = true)
            }
            require(kind == "http" && !spec.operation.startsWith("inspect") && count < requestLimit && budget > 0)
            onFirstHttp()
            val request = spec.policy.authorize(wire.request())
            val submit = (login || interaction) && request.method == SiteHttpMethod.POST
            if (interaction && submit) require(submitted.isEmpty())
            if (submit) require(!authorized && submitted.add(request.url))
            val response = spec.policy.execute(http, request)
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

    private fun scheduleSweep(nextDelayMs: Long?) {
        synchronized(sweepLock) {
            sweepJob?.cancel()
            sweepJob = if (nextDelayMs == null) {
                null
            } else {
                sweepScope.launch {
                    var delayMs = nextDelayMs
                    while (delayMs != null) {
                        delay(delayMs)
                        delayMs = warmPool.sweepExpired()
                    }
                }
            }
        }
    }

    private companion object {
        val RESPONSE_HEADERS = setOf("content-type", "content-range", "retry-after", "date", "cf-mitigated")
    }
}
