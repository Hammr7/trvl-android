package com.trvl.app.usenet

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class ArticleMissing : IOException("Article unavailable")
open class NntpException(message: String) : IOException(message)

/** The server answered that the user or the password is wrong (481, 482), not that it is busy or unavailable. */
class NntpLoginRefused : NntpException("Usenet login refused")

/** One worker owns the connection. Closing the transport also interrupts an outstanding TLS read. */
internal open class NntpClient(private val server: UsenetAccount) : AutoCloseable {
    private val transport = Socket()
    private lateinit var secure: SSLSocket
    private lateinit var input: InputStream
    private val block = ByteArray(64 * 1024)
    private val line = ByteArray(4096)
    private var offset = 0
    private var limit = 0

    open fun connect() {
        require(server.isComplete)
        transport.soTimeout = 45_000
        transport.connect(InetSocketAddress(server.host, server.port), 15_000)
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        secure = factory.createSocket(transport, server.host, server.port, true) as SSLSocket
        secure.sslParameters = secure.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        secure.startHandshake()
        input = secure.inputStream
        if (reply() !in 200..201) throw NntpException("NNTP greeting rejected")
        var code = request("AUTHINFO USER", server.user)
        if (code == 381) code = request("AUTHINFO PASS", server.password)
        if (code == 481 || code == 482) throw NntpLoginRefused()
        if (code != 281) throw NntpException("Usenet authentication failed")
    }

    private fun request(verb: String, argument: String): Int {
        require(argument.none { it.isISOControl() })
        val bytes = "$verb $argument\r\n".toByteArray()
        require(bytes.size <= 512)
        secure.outputStream.write(bytes)
        secure.outputStream.flush()
        return reply()
    }

    private fun reply(): Int {
        val n = readLine()
        if (n !in 3..510 || (n > 3 && line[3] != 32.toByte())) throw NntpException("Invalid NNTP response")
        return String(line, 0, 3, Charsets.US_ASCII).toIntOrNull() ?: throw NntpException("Invalid NNTP status")
    }

    // BODY by message ID does not require selecting a newsgroup.
    open fun fetch(segment: NzbSegment, output: ByteArray): DecodedPart {
        require(validArticleId(segment.messageId))
        when (request("BODY", segment.messageId)) {
            222 -> Unit
            423, 430 -> throw ArticleMissing()
            else -> throw NntpException("Article request failed")
        }
        val decoder = YencDecoder(output)
        var received = 0
        while (true) {
            val n = readLine()
            if (n == 1 && line[0] == DOT) return decoder.finish()
            received += n + 2
            if (received > MAX_ARTICLE) throw NntpException("Article too large")
            val stuffed = n > 0 && line[0] == DOT
            if (stuffed && (n < 2 || line[1] != DOT)) throw NntpException("Malformed NNTP body")
            decoder.accept(line, if (stuffed) 1 else 0, n)
        }
    }

    /** Consume CRLF across packet boundaries without allocating a String for every payload line. */
    private fun readLine(): Int {
        var count = 0
        while (true) {
            if (offset == limit) {
                limit = input.read(block)
                if (limit < 0) throw EOFException()
                offset = 0
            }
            val start = offset
            while (offset < limit && block[offset] != 10.toByte()) offset++
            val size = offset - start
            if (count + size > line.size) throw NntpException("NNTP line too long")
            block.copyInto(line, count, start, offset)
            count += size
            if (offset < limit) {
                offset++
                if (count == 0 || line[count - 1] != 13.toByte()) throw NntpException("Expected CRLF")
                return count - 1
            }
        }
    }

    override fun close() {
        runCatching { transport.close() }
        if (::secure.isInitialized) runCatching { secure.close() }
    }

    private companion object { const val DOT: Byte = 46 }
}
