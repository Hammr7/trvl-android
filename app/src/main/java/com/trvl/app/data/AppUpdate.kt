package com.trvl.app.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.trvl.app.BuildConfig
import com.trvl.app.net.httpGet
import com.trvl.app.net.httpRequest
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject

/** A published version of trvl: GitHub's release `vX.Y.Z` with the asset `trvl-X.Y.Z.apk`. */
data class AppRelease(val version: String, val notes: String, val url: String, val size: Long, val sha256: String) {
    fun toJson() = JSONObject().put("version", version).put("notes", notes).put("url", url).put("size", size).put("sha256", sha256)

    companion object {
        const val REPO = "Hammr7/trvl-android"
        const val MAX_APK_BYTES = 200L * 1024 * 1024
        private const val MAX_NOTES = 4_000
        private val VERSION = Regex("""\d{1,4}\.\d{1,4}\.\d{1,4}""")
        private val SHA256 = Regex("[0-9a-f]{64}")

        /** GitHub's answer for the latest release; null when it is not one this app can install. */
        fun parse(json: JSONObject): AppRelease? {
            val version = json.optString("tag_name").removePrefix("v")
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null
            val assets = json.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == "trvl-$version.apk" } ?: return null
            return AppRelease(
                version, plainNotes(json.optString("body")), apk.optString("browser_download_url"),
                apk.optLong("size"), apk.optString("digest").removePrefix("sha256:"),
            ).takeIf { it.valid() }
        }

        fun stored(json: JSONObject) = AppRelease(
            json.optString("version"), json.optString("notes"), json.optString("url"), json.optLong("size"), json.optString("sha256"),
        ).takeIf { it.valid() }

        /** The notes are Markdown: only its bold and lists are used, and how to install by hand is no news here. */
        internal fun plainNotes(body: String) = body.replace("\r", "").substringBefore("**Instalación**").replace("**", "")
            .replace(Regex("(?m)^- "), "• ").trim().take(MAX_NOTES)
    }

    private fun valid() = VERSION.matches(version) && SHA256.matches(sha256) && size in 1..MAX_APK_BYTES &&
        url == "https://github.com/$REPO/releases/download/v$version/trvl-$version.apk"

    fun newerThan(installed: String): Boolean {
        fun parts(v: String) = v.split('.').map { it.toIntOrNull() ?: 0 }
        return parts(version).zip(parts(installed)).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } ?: false
    }
}

/** The user said no in Android's own dialog. */
class UpdateDeclined : IOException()

/**
 * Updates from GitHub's releases: found at most once a day, installed only when the user says so. Android itself refuses
 * an APK that isn't signed like the installed one, so this is off in debug and perf builds ([enabled]).
 */
class AppUpdates(private val context: Context, private val prefs: UserPrefs, private val scope: CoroutineScope) {
    /** The version being offered on screen, over any screen but the player. */
    val offered = mutableStateOf<AppRelease?>(null)

    private fun found(): AppRelease? = prefs.updateFound?.let { runCatching { AppRelease.stored(JSONObject(it)) }.getOrNull() }
        ?.takeIf { it.newerThan(BuildConfig.VERSION_NAME) }

    /** Each time the app comes to the front. A version turned down is not offered again by itself. */
    fun onAppShown() {
        if (!enabled || !prefs.updateCheck) return
        scope.launch {
            val since = System.currentTimeMillis() - prefs.updateCheckedAt
            // Offline or refused: silent, tried again the next time the app is opened.
            if (since !in 0 until CHECK_EVERY_MS) runCatching { check() }
            found()?.takeIf { it.version != prefs.updateDeclined }?.let { offered.value = it }
        }
    }

    /** Asks GitHub now. The newer version, or null when this is the latest. */
    suspend fun check(): AppRelease? {
        val answer = runInterruptible(Dispatchers.IO) {
            httpGet("https://api.github.com/repos/${AppRelease.REPO}/releases/latest", 1L shl 20, HEADERS + ("Accept" to "application/vnd.github+json"))
        }
        if (answer.status != 200) throw IOException("HTTP ${answer.status}")
        val release = AppRelease.parse(JSONObject(answer.body.decodeToString()))
        prefs.setUpdateFound(release?.toJson()?.toString(), System.currentTimeMillis())
        return found()
    }

    fun decline(release: AppRelease) {
        prefs.updateDeclined = release.version
        offered.value = null
    }

    /**
     * Downloads straight into Android's installer and hands it over only if every byte matches GitHub's SHA-256. Returns
     * only by throwing: a finished update closes the app. Cancelling drops what was downloaded.
     */
    suspend fun install(release: AppRelease, progress: (Float) -> Unit) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        params.setSize(release.size)
        // From the second update on, Android can skip its own question: the user has just pressed Update here.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = runInterruptible(Dispatchers.IO) { installer.createSession(params) }
        var receiver: BroadcastReceiver? = null
        try {
            installer.openSession(id).use { session ->
                runInterruptible(Dispatchers.IO) { download(release, session, progress) }
                val result = CompletableDeferred<Unit>()
                receiver = listen(id, result)
                val intent = Intent(ACTION).setPackage(context.packageName)
                // Mutable: the installer adds its answer to it.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
                result.await()
            }
        } finally {
            receiver?.let(context::unregisterReceiver)
            runCatching { installer.abandonSession(id) }
        }
    }

    private fun download(release: AppRelease, session: PackageInstaller.Session, progress: (Float) -> Unit) {
        val hash = MessageDigest.getInstance("SHA-256")
        var done = 0L
        session.openWrite("trvl.apk", 0, release.size).use { file ->
            val out = object : OutputStream() {
                override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                override fun write(b: ByteArray, off: Int, len: Int) {
                    file.write(b, off, len)
                    hash.update(b, off, len)
                    done += len
                    progress(done.toFloat() / release.size)
                }
            }
            val status = httpRequest(release.url, out, release.size, HEADERS)
            if (status != 200) throw IOException("HTTP $status")
            session.fsync(file)
        }
        val sha256 = hash.digest().joinToString("") { "%02x".format(it) }
        if (done != release.size || sha256 != release.sha256) throw IOException("the download is damaged")
    }

    private fun listen(id: Int, result: CompletableDeferred<Unit>): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != id) return
                when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        val ask = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        runCatching { context.startActivity(ask!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { result.completeExceptionally(IOException("Android can't ask for confirmation", it)) }
                    }
                    PackageInstaller.STATUS_SUCCESS -> result.complete(Unit)
                    PackageInstaller.STATUS_FAILURE_ABORTED -> result.completeExceptionally(UpdateDeclined())
                    else -> result.completeExceptionally(
                        IOException(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.take(200) ?: "installer status $status"),
                    )
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        return receiver
    }

    companion object {
        val enabled = BuildConfig.SELF_UPDATE
        private const val ACTION = "com.trvl.app.UPDATE_STATUS"
        private const val CHECK_EVERY_MS = 24L * 60 * 60 * 1000
        private val HEADERS = mapOf("User-Agent" to "trvl-android/${BuildConfig.VERSION_NAME}")
    }
}
