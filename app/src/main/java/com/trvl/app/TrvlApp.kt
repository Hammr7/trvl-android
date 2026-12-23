package com.trvl.app

import android.app.Application
import com.trvl.app.data.CatalogStore
import com.trvl.app.data.Playback
import com.trvl.app.data.Secrets
import com.trvl.app.debrid.Debrid
import androidx.core.content.edit
import com.trvl.app.work.CatalogWork
import com.trvl.app.nebula.ConfigImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Process-wide state: the catalog outlives activities (rotation, returning from the player). */
class TrvlApp : Application() {
    lateinit var updates: com.trvl.app.data.AppUpdates
        private set
    lateinit var catalog: CatalogStore
        private set

    lateinit var userPrefs: com.trvl.app.data.UserPrefs
        private set

    lateinit var themes: com.trvl.app.themes.ThemeStore
        private set

    /** The launch-time open and sync; the background worker waits for it instead of racing it. */
    lateinit var startup: Job
        private set

    override fun onCreate() {
        super.onCreate()
        com.trvl.app.data.CrashLog.install(this)
        userPrefs = com.trvl.app.data.UserPrefs(getSharedPreferences("settings", MODE_PRIVATE))
        com.trvl.app.ui.interfaceMode.value = userPrefs.interfaceMode
        themes = com.trvl.app.themes.ThemeStore(this, userPrefs).apply { load() }
        com.trvl.app.ui.chosenTheme.value = com.trvl.app.ui.themeOf(userPrefs.theme)
        Playback.secrets = Secrets(getSharedPreferences("secrets", MODE_PRIVATE))
        com.trvl.app.player.FileFactsStore.init(this)
        Playback.displays = getSystemService(android.hardware.display.DisplayManager::class.java)
        com.trvl.app.data.TmdbLogos.init(this)
        // Debug and perf builds may carry test keys from local.properties. Each is sealed once, exactly as if typed in Settings,
        // so Settings shows what is used and Remove sticks until the app's data is cleared.
        val prefs = getSharedPreferences("debug", MODE_PRIVATE)
        if (BuildConfig.DEBUG_REBORN_URL.isNotEmpty() && !prefs.getBoolean("rebornSeeded", false)) {
            val secrets = Playback.secrets
            if (secrets.rebornUrl.isEmpty() && secrets.validCatalogs(BuildConfig.DEBUG_REBORN_URL, BuildConfig.DEBUG_REBORN_KEY, true)) {
                secrets.setCatalogs(BuildConfig.DEBUG_REBORN_URL, BuildConfig.DEBUG_REBORN_KEY, true, secrets.nebulaEnabled)
                prefs.edit { putBoolean("rebornSeeded", true) }
            }
        }
        if (BuildConfig.DEBUG_USENET != "[]" && !prefs.getBoolean("usenetSeeded", false)) {
            if (Playback.secrets.usenetAccounts.isEmpty()) {
                val servers = org.json.JSONArray(BuildConfig.DEBUG_USENET)
                for (i in 0 until servers.length()) {
                    val item = servers.getJSONObject(i)
                    item.put("enabled", true).put("name", item.getString("host"))
                }
                Playback.secrets.setUsenetAccounts(com.trvl.app.usenet.parseAccounts(servers))
            }
            prefs.edit { putBoolean("usenetSeeded", true) }
        }
        if (BuildConfig.DEBUG_ALLDEBRID_KEY.isNotEmpty() && !prefs.getBoolean("alldebridSeeded", false)) {
            Playback.secrets.setKey(Debrid.ALLDEBRID, BuildConfig.DEBUG_ALLDEBRID_KEY)
            prefs.edit { putBoolean("alldebridSeeded", true) }
        }
        if (BuildConfig.DEBUG_TMDB_KEY.isNotEmpty() && !prefs.getBoolean("tmdbSeeded", false)) {
            Playback.secrets.setTmdbKey(BuildConfig.DEBUG_TMDB_KEY)
            prefs.edit { putBoolean("tmdbSeeded", true) }
        }
        val scope = MainScope()
        updates = com.trvl.app.data.AppUpdates(this, userPrefs, scope)
        catalog = CatalogStore(filesDir, "trvl-android/${packageManager.getPackageInfo(packageName, 0).versionName}", scope)
        // Open what's on disk, then sync on launch (decided: launch + daily + "Sync now").
        startup = scope.launch {
            catalog.open()
            seedDebugCatalog(prefs)
            userPrefs.catalogBoot?.let { catalog.refresh(it) }
        }
        // Idempotent (KEEP): re-asserts the setting on every start, so an update or a cleared job queue heals itself.
        CatalogWork.apply(this, userPrefs.backgroundSync)
    }

    /**
     * Debug builds may carry the addon ZIP from local.properties: imported once, through the same code path as
     * Settings, when no catalog is configured. A failure is retried on the next launch; nothing is logged (the URL is
     * user configuration).
     */
    private suspend fun seedDebugCatalog(prefs: android.content.SharedPreferences) {
        val url = BuildConfig.DEBUG_CATALOG_ZIP
        if (url.isEmpty() || userPrefs.catalogBoot != null || prefs.getBoolean("catalogSeeded", false)) return
        val imported = runCatching { withContext(Dispatchers.IO) { ConfigImporter.download(url) } }.getOrNull() ?: return
        ConfigImporter.install(imported, userPrefs)
        prefs.edit { putBoolean("catalogSeeded", true) }
    }
}
