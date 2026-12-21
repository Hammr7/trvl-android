package com.trvl.app.usenet

import android.app.ActivityManager
import android.content.Context

/** Share one playback allowance between NNTP, decoded parts and the engine's own read-ahead. */
fun usenetBudget(context: Context): Int {
    val runtime = Runtime.getRuntime()
    val headroom = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    val lowRam = context.getSystemService(ActivityManager::class.java)?.isLowRamDevice != false
    val ceiling = (if (lowRam) 32L else 96L) * 1024 * 1024
    return minOf(runtime.maxMemory() / 3, headroom / 2, ceiling).coerceAtLeast(0).toInt()
}
