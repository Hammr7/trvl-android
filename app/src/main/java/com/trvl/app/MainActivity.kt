package com.trvl.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import com.trvl.app.data.Library
import com.trvl.app.ui.App
import com.trvl.app.ui.TrvlTheme
import com.trvl.app.ui.appTheme
import com.trvl.app.work.HomeRows
import com.trvl.app.work.TitleRef
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private lateinit var library: Library
    private val requested = mutableStateOf<TitleRef?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Light icons, as nearly every theme is dark, whatever the device's; a light one changes them below.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Convenience data on this device only (not secret): plain app-private preferences, as Replayer.
        val prefs = getSharedPreferences("library", MODE_PRIVATE)
        library = Library(prefs.getString("json", null)) { prefs.edit { putString("json", it) } }
        val app = application as TrvlApp
        val userPrefs = app.userPrefs
        val catalog = app.catalog
        // Not on a restart or from the recent apps: the title was opened then already.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) requested.value = HomeRows.requested(intent)
        setContent {
            val light = appTheme.value.light
            SideEffect { WindowCompat.getInsetsController(window, window.decorView).run { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light } }
            TrvlTheme { App(library, userPrefs, catalog, app.updates, requested) }
        }
    }

    override fun onStart() {
        super.onStart()
        (application as TrvlApp).updates.onAppShown()
    }

    // singleTop: a card on the TV's home screen reaches the app that is already open.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        HomeRows.requested(intent)?.let { requested.value = it }
    }

    // Leaving the app is when the TV's home screen is about to be seen (Google asks for it within 5 s).
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) thread { HomeRows.update(applicationContext, (application as TrvlApp).catalog.current) { library } }
    }

    // The player sees every key first, so the remote works even when Compose focus is lost.
    // Lint's RestrictedApi here is a known false positive (as in Replayer): ComponentActivity inherits the public
    // Activity.dispatchKeyEvent through androidx.core's restricted ComponentActivity.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        com.trvl.app.player.PlayerKeys.handler?.invoke(event) == true || super.dispatchKeyEvent(event)
}
