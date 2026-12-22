package com.trvl.app.player

private const val MB = 1L shl 20

/**
 * How much video is kept in the app's memory: [chunkBytes] for [ParallelHttpDataSource] (its window is 12 of them) and
 * [playerBytes] for the engine's own buffer, null for the engine's default.
 */
data class ReadAhead(val chunkBytes: Int, val playerBytes: Int?) {
    companion object {
        /**
         * With room, both at full size: about 235 MB together. TV boxes often allow an app 256 MB or less for everything,
         * and running out closes it, so there the two take under half of [maxHeap] (3/16 and 1/4).
         */
        fun of(maxHeap: Long = Runtime.getRuntime().maxMemory()): ReadAhead =
            if (maxHeap >= 448 * MB) ReadAhead((8 * MB).toInt(), null)
            else ReadAhead((maxHeap / 64).coerceIn(MB, 8 * MB).toInt(), (maxHeap / 4).toInt())
    }
}
