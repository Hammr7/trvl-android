package com.trvl.app.data

import androidx.compose.runtime.mutableStateOf
import com.trvl.app.catalog.CatalogRepository
import com.trvl.app.nebula.Boot
import com.trvl.app.nebula.HttpsTransport
import com.trvl.app.nebula.NebulaError
import com.trvl.app.nebula.NebulaException
import com.trvl.app.nebula.NebulaSync
import com.trvl.app.nebula.SyncProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/** What the UI shows about the catalog. */
sealed interface CatalogState {
    data object Empty : CatalogState
    data class Syncing(val progress: SyncProgress?) : CatalogState
    data class Ready(val repo: CatalogRepository) : CatalogState
    data class Failed(val error: NebulaException, val repo: CatalogRepository?) : CatalogState
}

/**
 * The local catalog and its sync. One per process. [state] is Compose state. After a sync that changed the file,
 * the old read connection is closed and a new one opened on the swapped-in catalog.
 */
private const val TAG = "trvl.sync"

class CatalogStore(dataDir: File, userAgent: String, private val scope: CoroutineScope) {
    private val sync = NebulaSync(HttpsTransport(userAgent), dataDir)
    val state = mutableStateOf<CatalogState>(CatalogState.Empty)

    /** Non-null while any sync runs (first or background): the progress for the top-left indicator. */
    val syncing = mutableStateOf<SyncProgress?>(null)
    private var job: Deferred<Boolean>? = null

    fun reload() {
        scope.async {
            job?.join()
            val old = current
            open()
            old?.close()
        }
    }

    /** Opens what's on disk (no network). */
    suspend fun open() {
        val repo = withContext(Dispatchers.IO) { runCatching { CatalogRepository.combined(sync.dbFile) }.getOrNull() }
        state.value = repo?.let { CatalogState.Ready(it) } ?: CatalogState.Empty
    }

    /** The catalog that can be read now, also while a sync runs or after one failed. */
    val current: CatalogRepository?
        get() = when (val s = state.value) {
            is CatalogState.Ready -> s.repo
            is CatalogState.Failed -> s.repo
            else -> null
        }

    /**
     * Brings the catalog up to date in the background. While a sync is running it starts nothing and returns that
     * one, so the app opening and the background worker never run two at once. The result is false if it failed.
     */
    fun refresh(boot: Boot): Deferred<Boolean> {
        job?.takeIf { it.isActive }?.let { return it }
        val before = current
        // Keep showing the catalog we have while syncing; only an empty app shows the progress screen.
        if (before == null) state.value = CatalogState.Syncing(null)
        syncing.value = SyncProgress.Checking
        val started = scope.async {
            try {
                val summary = withContext(Dispatchers.IO) {
                    // Time per phase in the log, to see where a slow sync spends it (no URLs or keys logged).
                    val start = System.nanoTime()
                    var phase: String? = null
                    var phaseStart = start
                    fun ms(from: Long) = (System.nanoTime() - from) / 1_000_000
                    runInterruptible {
                        sync.refresh(boot) { p ->
                            val name = p::class.simpleName
                            if (name != phase) {
                                phase?.let { android.util.Log.i(TAG, "sync phase $it: ${ms(phaseStart)} ms") }
                                phase = name
                                phaseStart = System.nanoTime()
                            }
                            syncing.value = p
                            if (before == null) state.value = CatalogState.Syncing(p)
                        }
                    }.also {
                        phase?.let { android.util.Log.i(TAG, "sync phase $it: ${ms(phaseStart)} ms") }
                        android.util.Log.i(TAG, "sync total: ${ms(start)} ms, updated=${it.updated}")
                    }
                }
                // Also when Nebula was just added again and its catalog on disk was already the newest.
                if (summary.updated || before == null || Playback.secrets.nebulaEnabled && !before.hasNebula) {
                    val repo = withContext(Dispatchers.IO) { CatalogRepository.combined(sync.dbFile) }
                    before?.close()
                    state.value = repo?.let { CatalogState.Ready(it) } ?: CatalogState.Empty
                }
                true
            } catch (e: NebulaException) {
                state.value = CatalogState.Failed(e, before)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Anything else (no space, no memory): said, instead of showing progress for ever.
                state.value = CatalogState.Failed(NebulaException(NebulaError.STORAGE, "sync failed: ${e.message}", e), before)
                false
            } finally {
                syncing.value = null
            }
        }
        job = started
        return started
    }
}
