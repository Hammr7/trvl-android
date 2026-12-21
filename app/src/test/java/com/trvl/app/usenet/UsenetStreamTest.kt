package com.trvl.app.usenet

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UsenetStreamTest {
    private val parts = 40
    private val size = 100_000
    private val total = parts.toLong() * size
    private val file = NzbFile("a.mkv", List(parts) { NzbSegment(it + 1, "<$it@x>") }, total)
    private fun account(user: String, connections: Int = 8, role: ServerRole = ServerRole.PARALLEL) =
        UsenetAccount("example.org", user, "fixture", connections = connections, role = role)

    private open inner class Fake(account: UsenetAccount) : NntpClient(account) {
        override fun connect() = Unit
        override fun fetch(segment: NzbSegment, output: ByteArray): DecodedPart {
            output.fill(segment.number.toByte(), 0, size)
            return DecodedPart(total, (segment.number - 1L) * size, size)
        }
    }

    private fun play(accounts: List<UsenetAccount>, client: (UsenetAccount) -> NntpClient) =
        UsenetStream(file, accounts, 32 * 1024 * 1024, 16, client).use { stream ->
            stream.start()
            val one = ByteArray(1)
            for (i in 0 until parts) {
                assertEquals(1, stream.read(i.toLong() * size, one, 0, 1) { false })
                assertEquals((i + 1).toByte(), one[0])
            }
        }

    @Test(timeout = 30_000) fun survivesABrokenConnection() {
        val failures = AtomicInteger()
        play(listOf(account("a"))) { a ->
            object : Fake(a) {
                override fun fetch(segment: NzbSegment, output: ByteArray): DecodedPart {
                    if (segment.number == 5 && failures.getAndIncrement() < 2) throw IOException("reset")
                    return super.fetch(segment, output)
                }
            }
        }
        assertEquals(3, failures.get())
    }

    @Test(timeout = 30_000) fun keepsToTheConnectionsTheServerAccepts() {
        val open = AtomicInteger()
        val refusals = AtomicInteger()
        play(listOf(account("a", connections = 8))) { a ->
            object : Fake(a) {
                private var counted = false
                override fun connect() {
                    if (open.incrementAndGet() > 2) {
                        open.decrementAndGet()
                        refusals.incrementAndGet()
                        throw NntpException("Usenet authentication failed")
                    }
                    counted = true
                }
                override fun fetch(segment: NzbSegment, output: ByteArray): DecodedPart {
                    Thread.sleep(20)
                    return super.fetch(segment, output)
                }
                override fun close() {
                    if (counted) open.decrementAndGet()
                    counted = false
                    super.close()
                }
            }
        }
        assertTrue("${refusals.get()} refusals", refusals.get() in 1..14)
    }

    @Test(timeout = 30_000) fun missingArticlesGoToTheBackupAtOnce() {
        val asked = AtomicInteger()
        play(listOf(account("main"), account("spare", role = ServerRole.BACKUP))) { a ->
            object : Fake(a) {
                override fun fetch(segment: NzbSegment, output: ByteArray): DecodedPart {
                    if (a.user == "main" && segment.number == 3) {
                        asked.incrementAndGet()
                        throw ArticleMissing()
                    }
                    return super.fetch(segment, output)
                }
            }
        }
        assertEquals(1, asked.get())
    }

    @Test(timeout = 30_000) fun givesUpOnAServerThatNeverAnswers() {
        val tries = AtomicInteger()
        assertThrows(NntpException::class.java) {
            play(listOf(account("a"))) { a ->
                object : Fake(a) {
                    override fun connect() {
                        tries.incrementAndGet()
                        throw IOException("unreachable")
                    }
                }
            }
        }
        assertEquals(4, tries.get())
    }
}
