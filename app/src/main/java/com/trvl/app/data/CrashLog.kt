package com.trvl.app.data

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import java.io.File
import java.io.IOException

/** Why trvl closed by itself. */
enum class ClosingReason { ERROR, NATIVE, FROZEN, MEMORY, SYSTEM }

/** [detail]: technical and in English, already without addresses or keys. */
data class Closing(val atMs: Long, val reason: ClosingReason, val detail: String)

/**
 * Why the app last closed by itself, told once the next time it opens. Kept on the device, never sent. Two sources: Android's own
 * record (11+; it outlives an update) and, for errors in the app's code, where they happened, which Android doesn't keep.
 */
object CrashLog {
    private const val KEPT = 5
    /** Older ones are no news: the first time this version runs, Android's record may go back weeks. */
    private const val NEWS_MS = 7 * 24 * 3_600_000L
    private const val SEEN = "seenAt"
    private const val FRAMES = 12
    private const val CAUSES = 3
    private const val SAME_CLOSING_MS = 10_000L
    private const val MAX_TRACE_BYTES = 8 shl 20

    private fun dir(context: Context) = File(context.filesDir, "crashes")

    /** Writes each uncaught error down, then lets Android close the app as always. */
    fun install(context: Context) {
        val dir = dir(context)
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                dir.mkdirs()
                File(dir, "${System.currentTimeMillis()}.txt").writeText("Thread ${thread.name}\n" + describe(e))
                saved(dir).drop(KEPT).forEach { it.delete() }
            }
            before?.uncaughtException(thread, e)
        }
    }

    private fun saved(dir: File) = dir.listFiles().orEmpty().filter { at(it) != null }.sortedByDescending { at(it) }
    private fun at(f: File) = f.name.removeSuffix(".txt").toLongOrNull()

    private fun prefs(context: Context) = context.getSharedPreferences("crashes", Context.MODE_PRIVATE)

    /** The last closing the user hasn't been told about. Blocking. */
    fun news(context: Context): Closing? = read(context).firstOrNull()?.takeIf {
        it.atMs > maxOf(prefs(context).getLong(SEEN, 0), System.currentTimeMillis() - NEWS_MS)
    }

    fun seen(context: Context, closing: Closing) = prefs(context).edit { putLong(SEEN, closing.atMs) }

    /** Newest first. */
    private fun read(context: Context): List<Closing> {
        val own = saved(dir(context)).mapNotNull { f ->
            runCatching { Closing(at(f)!!, ClosingReason.ERROR, f.readText()) }.getOrNull()
        }
        val android = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { recorded(context) }.getOrDefault(emptyList()) else emptyList()
        return merge(own, android)
    }

    /** An error both sources know is shown once, with the app's own detail. */
    internal fun merge(own: List<Closing>, android: List<Closing>): List<Closing> =
        (own + android.filterNot { a -> a.reason == ClosingReason.ERROR && own.any { kotlin.math.abs(it.atMs - a.atMs) < SAME_CLOSING_MS } })
            .sortedByDescending { it.atMs }.take(KEPT)

    @RequiresApi(Build.VERSION_CODES.R)
    private fun recorded(context: Context): List<Closing> =
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0).mapNotNull { e ->
            val reason = when (e.reason) {
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> ClosingReason.ERROR
                ApplicationExitInfo.REASON_CRASH_NATIVE -> ClosingReason.NATIVE
                ApplicationExitInfo.REASON_ANR -> ClosingReason.FROZEN
                // An update, the app ending by itself, or the user stopping it.
                ApplicationExitInfo.REASON_EXIT_SELF, ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED,
                ApplicationExitInfo.REASON_PERMISSION_CHANGE, REASON_PACKAGE_STATE_CHANGE, REASON_PACKAGE_UPDATED -> return@mapNotNull null
                // Android clears apps nobody is looking at all the time: only news if this one was on screen.
                else -> when {
                    e.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> return@mapNotNull null
                    e.reason == ApplicationExitInfo.REASON_LOW_MEMORY -> ClosingReason.MEMORY
                    else -> ClosingReason.SYSTEM
                }
            }
            val trace = runCatching {
                when (reason) {
                    ClosingReason.NATIVE -> e.traceInputStream?.use { NativeCrash.describe(readCapped(it)) }
                    ClosingReason.FROZEN -> e.traceInputStream?.use { mainThread(readCapped(it).decodeToString()) }
                    else -> null
                }
            }.getOrNull()
            val summary = "reason ${e.reason}, status ${e.status}, memory ${e.rss / 1024} MB" + (e.description?.let { ", $it" } ?: "")
            Closing(e.timestamp, reason, redact(listOfNotNull(summary, trace).joinToString("\n")))
        }

    // ApplicationExitInfo's constants, from Android 14 on.
    private const val REASON_PACKAGE_STATE_CHANGE = 15
    private const val REASON_PACKAGE_UPDATED = 16

    private fun readCapped(input: java.io.InputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        com.trvl.app.net.copyCapped(input, out, MAX_TRACE_BYTES.toLong(), "trace")
        return out.toByteArray()
    }

    /** What the main thread was doing, from Android's dump of a frozen app. */
    internal fun mainThread(trace: String): String? = trace.lineSequence().dropWhile { !it.startsWith("\"main\"") }
        .takeWhile { it.isNotBlank() }.filter { it.trimStart().startsWith("at ") || it.trimStart().startsWith("native: ") }
        .take(FRAMES).joinToString("\n") { it.trim() }.ifEmpty { null }

    internal fun describe(e: Throwable): String = generateSequence(e) { it.cause }.take(CAUSES).joinToString("\nCaused by ") { t ->
        // What a network or file error says is mostly the address it was about.
        val said = t.message?.takeIf { t !is IOException }?.let { ": " + redact(it).take(300) }.orEmpty()
        t.javaClass.name + said + t.stackTrace.take(FRAMES).joinToString("") { "\n  at $it" }
    }

    private val SECRETS = listOf(
        Regex("""\b[a-zA-Z][a-zA-Z0-9+.-]*://\S+"""), // any URL
        Regex("""\b\d{1,3}(\.\d{1,3}){3}\b"""), // an IP address
        Regex("""\b(?=[A-Za-z_-]*\d)[A-Za-z0-9_-]{20,}\b"""), // long and with digits, as keys are
    )

    /** Meant to be shown to someone else: no addresses, no keys. */
    internal fun redact(text: String): String = SECRETS.fold(text) { s, r -> r.replace(s, "[…]") }
}
