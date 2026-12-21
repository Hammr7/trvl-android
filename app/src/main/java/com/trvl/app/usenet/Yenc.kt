package com.trvl.app.usenet

import java.util.zip.CRC32

internal data class DecodedPart(val total: Long, val start: Long, val size: Int)

/** Incremental decoder. Only the header and trailer lines need text conversion. */
internal class YencDecoder(private val output: ByteArray) {
    private var total = 0L
    private var start = 0L
    private var end = 0L
    private var written = 0
    private var complete = false
    private var multipart = false

    fun accept(bytes: ByteArray, from: Int, endOffset: Int) {
        if (from == endOffset) return
        require(!complete)
        if (endOffset - from >= 2 && bytes[from] == ESC && bytes[from + 1] == 121.toByte()) {
            val header = String(bytes, from, endOffset - from, Charsets.ISO_8859_1)
            val fields = header.substringBefore(" name=").split(' ').drop(1).associate {
                it.substringBefore('=') to it.substringAfter('=', "")
            }
            when (header.substringBefore(' ')) {
                "=ybegin" -> {
                    require(total == 0L && written == 0)
                    total = fields.getValue("size").toLong()
                    require(total > 0)
                    multipart = "part" in fields
                }
                "=ypart" -> {
                    require(written == 0 && end == 0L)
                    start = fields.getValue("begin").toLong() - 1
                    end = fields.getValue("end").toLong()
                    require(start >= 0 && end > start && end <= total)
                    multipart = true
                }
                "=yend" -> {
                    require(total > 0 && written > 0 && fields.getValue("size").toInt() == written)
                    require(if (multipart) end == start + written else total == written.toLong())
                    // The final multipart article may also carry a whole-file CRC, invalid for this part alone.
                    val checksum = if (multipart) fields["pcrc32"] else fields["crc32"]
                    if (checksum != null) {
                        val crc = CRC32()
                        crc.update(output, 0, written)
                        // Some posters drop the leading zeros.
                        require(checksum.length in 1..8 && checksum.toLong(16) == crc.value)
                    }
                    complete = true
                }
                else -> throw NntpException("Invalid yEnc control line")
            }
            return
        }
        require(total > 0 && (!multipart || end > 0))
        var i = from
        while (i < endOffset) {
            var value = bytes[i++].toInt()
            if (value == 61) {
                require(i < endOffset)
                value = bytes[i++].toInt() - 64
            }
            require(written < output.size)
            output[written++] = (value - 42).toByte()
        }
    }

    fun finish(): DecodedPart {
        require(complete)
        return DecodedPart(total, start, written)
    }

    private companion object { const val ESC: Byte = 61 }
}
