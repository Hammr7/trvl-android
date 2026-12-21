package com.trvl.app.usenet

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec

/** The screen owns the stream. Closing a range (including an MPV seek) only releases this reader. */
@UnstableApi
class UsenetDataSource(private val stream: UsenetStream) : BaseDataSource(true) {
    class Factory(private val session: UsenetStream) : DataSource.Factory {
        override fun createDataSource() = UsenetDataSource(session)
    }

    @Volatile private var opened: DataSpec? = null
    // Extractors often request only a few bytes. Amortize locking without copying a whole article.
    private val scratch = ByteArray(minOf(stream.partSize, 64 * 1024))
    private var start = 0L
    private var buffered = 0
    private var position = 0L
    private var end = 0L

    override fun getUri(): Uri? = opened?.uri

    override fun open(dataSpec: DataSpec): Long {
        check(opened == null)
        transferInitializing(dataSpec)
        position = dataSpec.position
        if (position > stream.totalSize) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        val available = stream.totalSize - position
        val length = dataSpec.length.takeUnless { it == C.LENGTH_UNSET.toLong() } ?: available
        end = position + minOf(length, available)
        opened = dataSpec
        transferStarted(dataSpec)
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        val request = checkNotNull(opened)
        val wanted = minOf(length.toLong(), end - position).toInt()
        val count = try {
            if (wanted >= scratch.size) {
                stream.read(position, buffer, offset, wanted) { opened !== request }
            } else {
                if (position < start || position >= start + buffered) {
                    buffered = stream.read(position, scratch, 0, scratch.size) { opened !== request }
                    start = position
                }
                val from = (position - start).toInt()
                val n = minOf(wanted, buffered - from)
                if (n > 0) scratch.copyInto(buffer, offset, from, from + n)
                n
            }
        } catch (e: java.io.IOException) {
            if (stream.failure != null) stream.close()
            throw e
        }
        if (count <= 0) return C.RESULT_END_OF_INPUT
        position += count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        if (opened == null) return
        opened = null
        stream.wakeReaders()
        transferEnded()
    }
}
