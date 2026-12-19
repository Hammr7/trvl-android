package com.trvl.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.edit
import com.trvl.app.data.Library
import com.trvl.app.ui.App
import com.trvl.app.ui.TrvlTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Always dark: light system-bar icons whatever the device's theme.
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        // Convenience data on this device only (not secret): plain app-private preferences, as Replayer.
        val prefs = getSharedPreferences("library", MODE_PRIVATE)
        val library = Library(prefs.getString("json", null)) { prefs.edit { putString("json", it) } }
        val app = application as TrvlApp
        val userPrefs = app.userPrefs
        val catalog = app.catalog
        setContent { TrvlTheme { App(library, userPrefs, catalog) } }
    }

    // The player sees every key first, so the remote works even when Compose focus is lost.
    // Lint's RestrictedApi here is a known false positive (as in Replayer): ComponentActivity inherits the public
    // Activity.dispatchKeyEvent through androidx.core's restricted ComponentActivity.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        com.trvl.app.player.PlayerKeys.handler?.invoke(event) == true || super.dispatchKeyEvent(event)
}
