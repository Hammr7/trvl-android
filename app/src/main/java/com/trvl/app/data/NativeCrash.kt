package com.trvl.app.data

/**
 * Android's record of a crash in native code: AOSP's `tombstone.proto` (system/core/debuggerd), of which only the signal,
 * the abort message and the crashed thread's backtrace are read. Unknown fields are skipped.
 */
internal object NativeCrash {
    private const val FRAMES = 12

    fun describe(tombstone: ByteArray): String? {
        val top = fields(tombstone)
        val tid = top.firstOrNull { it.number == 6 }?.value
        val signal = top.firstOrNull { it.number == 10 }?.let { fields(it.bytes) }.orEmpty()
        val abort = top.firstOrNull { it.number == 14 }?.text()
        // map<tid, Thread>: each entry is key = 1, value = 2.
        val thread = top.filter { it.number == 16 }.map { fields(it.bytes) }
            .firstOrNull { entry -> entry.firstOrNull { it.number == 1 }?.value == tid }?.firstOrNull { it.number == 2 }?.let { fields(it.bytes) }.orEmpty()
        val frames = thread.filter { it.number == 4 }.take(FRAMES).map { f ->
            val frame = fields(f.bytes)
            val function = frame.firstOrNull { it.number == 4 }?.text().orEmpty()
            val file = frame.firstOrNull { it.number == 6 }?.text().orEmpty().substringAfterLast('/')
            "  at $file $function".trimEnd() + " +0x" + java.lang.Long.toHexString(frame.firstOrNull { it.number == 1 }?.value ?: 0)
        }
        val head = listOfNotNull(
            signal.firstOrNull { it.number == 2 }?.text(), signal.firstOrNull { it.number == 4 }?.text(),
            thread.firstOrNull { it.number == 2 }?.text()?.let { "thread $it" },
        ).joinToString(" ")
        return (listOf(head, abort.orEmpty()) + frames).filter { it.isNotBlank() }.joinToString("\n").ifEmpty { null }
    }

    private class Field(val number: Int, val value: Long, val bytes: ByteArray) { fun text() = bytes.decodeToString() }

    /** One protobuf message's fields; stops at the first thing that isn't one. */
    private fun fields(b: ByteArray): List<Field> {
        val out = ArrayList<Field>()
        var i = 0
        fun varint(): Long {
            var v = 0L
            var shift = 0
            while (i < b.size && shift < 64) {
                val x = b[i++].toInt()
                v = v or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) break
                shift += 7
            }
            return v
        }
        while (i < b.size) {
            val tag = varint()
            val number = (tag ushr 3).toInt()
            when ((tag and 7).toInt()) {
                0 -> out += Field(number, varint(), EMPTY)
                1 -> i += 8
                2 -> {
                    val n = varint()
                    if (n < 0 || n > b.size - i) return out
                    out += Field(number, 0, b.copyOfRange(i, i + n.toInt()))
                    i += n.toInt()
                }
                5 -> i += 4
                else -> return out
            }
        }
        return out
    }

    private val EMPTY = ByteArray(0)
}
