package com.trvl.app

import android.app.Application
import com.trvl.app.data.CatalogStore
import com.trvl.app.data.Playback
import com.trvl.app.data.Secrets
import com.trvl.app.debrid.Debrid
import androidx.core.content.edit
import com.trvl.app.work.CatalogWork
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch

/** Process-wide state: the catalog outlives activities (rotation, returning from the player). */
class TrvlApp : Application() {
    lateinit var catalog: CatalogStore
        private set

    lateinit var userPrefs: com.trvl.app.data.UserPrefs
        private set

    /** The launch-time open and sync; the background worker waits for it instead of racing it. */
    lateinit var startup: Job
        private set

    override fun onCreate() {
        super.onCreate()
        userPrefs = com.trvl.app.data.UserPrefs(getSharedPreferences("settings", MODE_PRIVATE))
        Playback.secrets = Secrets(getSharedPreferences("secrets", MODE_PRIVATE))
        com.trvl.app.data.TmdbLogos.init(this)
        // Debug builds may carry a test key from local.properties; it is sealed once, and Remove in Settings sticks
        // until the app's data is cleared.
        val prefs = getSharedPreferences("debug", MODE_PRIVATE)
        if (BuildConfig.DEBUG_ALLDEBRID_KEY.isNotEmpty() && !prefs.getBoolean("alldebridSeeded", false)) {
            Playback.secrets.setKey(Debrid.ALLDEBRID, BuildConfig.DEBUG_ALLDEBRID_KEY)
            prefs.edit { putBoolean("alldebridSeeded", true) }
        }
        val scope = MainScope()
        catalog = CatalogStore(filesDir, "trvl-android/${packageManager.getPackageInfo(packageName, 0).versionName}", scope)
        // Open what's on disk, then sync on launch (decided: launch + daily + "Sync now").
        startup = scope.launch { catalog.open(); userPrefs.catalogBoot?.let { catalog.refresh(it) } }
        // Idempotent (KEEP): re-asserts the setting on every start, so an update or a cleared job queue heals itself.
        CatalogWork.apply(this, userPrefs.backgroundSync)
    }
}
