package com.example.kazumispatial.p66caffa2.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.MainThread
import com.example.kazumispatial.bridge.SpatialBangumiSubject
import com.example.kazumispatial.bridge.SpatialCoreApi
import com.example.kazumispatial.bridge.SpatialCoreEvents
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.dart.DartExecutor
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private const val STARTUP_TIMEOUT_MS = 20_000L
private const val REQUEST_TIMEOUT_MS = 30_000L

internal class SpatialCoreRuntime(context: Context) : AutoCloseable {
    private val applicationContext = context.applicationContext
    private var lease: SharedCore? = null
    private val closed = AtomicBoolean()

    suspend fun start() {
        withContext(Dispatchers.Main.immediate) { readyApi() }
    }

    suspend fun localStorageReadyAtMs(): Long? = withContext(Dispatchers.Main.immediate) {
        readyApi()
        lease?.readyAtMs
    }

    suspend fun getSubject(subjectId: Long): SpatialBangumiSubject =
        request { getSubject(subjectId) }

    suspend fun searchSubjects(query: String): List<SpatialBangumiSubject> =
        request { searchSubjects(query) }

    suspend fun <T> request(
        timeoutMs: Long? = REQUEST_TIMEOUT_MS,
        query: suspend SpatialCoreApi.() -> T,
    ): T =
        withContext(Dispatchers.Main.immediate) {
            val api = readyApi()
            if (timeoutMs == null) api.query() else withTimeout(timeoutMs) { api.query() }
        }

    @MainThread
    private suspend fun readyApi(): SpatialCoreApi {
        check(!closed.get()) { "The Kazumi core lease is closed" }
        val core = lease ?: run {
            val owner = sharedCore ?: SharedCore(applicationContext)
            sharedCore = owner
            owner.consumers++
            lease = owner
            owner
        }
        val api = core.awaitApi()
        check(!closed.get()) { "The Kazumi core lease is closed" }
        return api
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        if (Looper.myLooper() === Looper.getMainLooper()) {
            releaseLease()
        } else {
            Handler(Looper.getMainLooper()).post { releaseLease() }
        }
    }

    @MainThread
    private fun releaseLease() {
        val core = lease ?: return
        lease = null
        if (--core.consumers == 0) {
            try {
                core.destroy()
            } finally {
                sharedCore = null
            }
        }
    }

    private companion object {
        var sharedCore: SharedCore? = null
    }
}

// Only the main thread owns the active engine and its consumer count.
private class SharedCore(private val context: Context) {
    var consumers = 0
    private var current: EngineAttempt? = null
    val readyAtMs: Long? get() = current?.readyAtMs

    suspend fun awaitApi(): SpatialCoreApi {
        val attempt = current ?: launchEngine()
        try {
            val api = withTimeoutOrNull(STARTUP_TIMEOUT_MS) {
                attempt.ready.await()
                attempt.api
            }
            return api ?: throw CoreStartupFailure("The Kazumi core did not become ready")
        } catch (failure: CoreStartupFailure) {
            // Leave the Pigeon callback before destroying the engine so it can deliver its reply.
            withContext(Dispatchers.Main) {
                if (current === attempt && (!attempt.ready.isCompleted || attempt.ready.isCancelled)) {
                    destroy(failure)
                }
            }
            throw failure
        }
    }

    private fun launchEngine(): EngineAttempt {
        try {
            val attempt = EngineAttempt(FlutterEngine(context))
            current = attempt
            val executor = attempt.engine.dartExecutor
            SpatialCoreEvents.setUp(executor.binaryMessenger, object : SpatialCoreEvents {
                override fun coreReady(ready: Boolean, errorCode: String?) {
                    if (ready) {
                        if (!attempt.ready.isCompleted) attempt.readyAtMs = SystemClock.elapsedRealtime()
                        attempt.ready.complete(Unit)
                    } else {
                        attempt.ready.completeExceptionally(
                            CoreStartupFailure(errorCode ?: "core_start_failed"),
                        )
                    }
                }
            })
            executor.executeDartEntrypoint(DartExecutor.DartEntrypoint.createDefault())
            return attempt
        } catch (failure: RuntimeException) {
            destroy()
            throw failure
        } catch (failure: LinkageError) {
            destroy()
            throw IllegalStateException("The Kazumi core could not load Flutter", failure)
        }
    }

    fun destroy(failure: CoreStartupFailure? = null) {
        val attempt = current ?: return
        current = null
        if (failure == null) {
            attempt.ready.cancel()
        } else {
            attempt.ready.completeExceptionally(failure)
        }
        SpatialCoreEvents.setUp(attempt.engine.dartExecutor.binaryMessenger, null)
        attempt.engine.destroy()
    }
}

private class CoreStartupFailure(message: String) : IllegalStateException(message)

private class EngineAttempt(val engine: FlutterEngine) {
    var readyAtMs: Long? = null
    val ready = CompletableDeferred<Unit>()
    val api = SpatialCoreApi(engine.dartExecutor.binaryMessenger)
}
