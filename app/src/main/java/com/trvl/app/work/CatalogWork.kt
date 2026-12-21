package com.trvl.app.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.trvl.app.TrvlApp
import com.trvl.app.data.Library
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** What the periodic catalog update does when the user's switch changes. */
enum class WorkAction { ENQUEUE, CANCEL }

/**
 * Periodic catalog sync (about every 24 h) with WorkManager: Wi-Fi (unmetered) and battery not low. Charging is not
 * required: a sync is a few MB at most and WorkManager's own guidance reserves that for heavy jobs.
 */
object CatalogWork {
    const val NAME = "catalog-sync"
    const val PERIOD_HOURS = 24L

    fun action(enabled: Boolean) = if (enabled) WorkAction.ENQUEUE else WorkAction.CANCEL

    /** Idempotent: KEEP leaves an already scheduled job (and its timing) alone. */
    fun apply(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        when (action(enabled)) {
            WorkAction.CANCEL -> wm.cancelUniqueWork(NAME)
            WorkAction.ENQUEUE -> wm.enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<CatalogWorker>(PERIOD_HOURS, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.UNMETERED)
                            .setRequiresBatteryNotLow(true)
                            .build(),
                    )
                    .build(),
            )
        }
    }
}

/** Runs the app's own sync ([com.trvl.app.data.CatalogStore.refresh]), then renews the TV's home rows; a failure just waits for the next try. */
class CatalogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as TrvlApp
        return try {
            app.startup.join() // the catalog on disk is opened first
            val boot = app.userPrefs.catalogBoot ?: return Result.success() // nothing imported yet: nothing to update
            if (!app.catalog.refresh(boot).await()) return Result.retry()
            // Read only: the app's own copy, if it is open, is the one that writes.
            withContext(Dispatchers.IO) {
                HomeRows.update(app, app.catalog.current) { Library(app.getSharedPreferences("library", Context.MODE_PRIVATE).getString("json", null)) {} }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }
}
