package com.trvl.app.usenet

import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock

class UsenetMemoryLow : IOException("Insufficient Usenet buffer")
class NoUsenetAccount : IOException("No enabled Usenet account")

/** One playback session. Each worker owns a TLS connection, opened only when it gets work. */
class UsenetStream internal constructor(
    private val file: NzbFile,
    accounts: List<UsenetAccount>,
    private val budget: Int,
    limit: Int,
    private val newClient: (UsenetAccount) -> NntpClient,
) : AutoCloseable {
    constructor(file: NzbFile, accounts: List<UsenetAccount>, budget: Int, limit: Int) : this(file, accounts, budget, limit, ::NntpClient)

    private val tiers = serverTiers(accounts)
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val cache = HashMap<Int, ByteArray>()
    private val recycled = ArrayDeque<ByteArray>()
    private val busy = HashSet<Int>()
    private val tried = HashMap<Int, MutableSet<String>>()
    /** Accounts whose failure on an article was a broken connection, not a missing article, and the rounds they were given. */
    private val broken = HashMap<Int, MutableSet<String>>()
    private val rounds = HashMap<Int, Int>()
    private val errors = HashMap<Int, IOException>()
    private val clients = HashSet<NntpClient>()
    private val connections = HashMap<String, Int>()
    /** An account that refused one more connection keeps to those it has, until the time given. */
    private val refused = HashMap<String, Pair<Int, Long>>()
    val playerBytes = budget / 2
    private val ceiling = minOf(limit.coerceIn(1, UsenetAccount.MAX_CONNECTIONS),
        tiers.flatten().sumOf { it.connections }, file.segments.size)
    private var slots = 1
    // MP4 indexes and Matroska cues can be at the end. Reserve one slot only when read-ahead still fits.
    private var tail = -1
    private var window = 1
    private var cursor = 0
    private var target = 1
    private var closed = false
    @Volatile var partSize = 0
        private set
    @Volatile var totalSize = 0L
        private set
    /** Bytes downloaded so far, for the info panel's speed. */
    val received = AtomicLong()
    @Volatile var failure: IOException? = null
        private set

    /** Probe just the first part before allocating the read window. Called once, off the UI thread. */
    fun start() {
        if (tiers.isEmpty()) throw NoUsenetAccount()
        if (file.segments.isEmpty() || file.segments.withIndex().any { (i, s) -> s.number != i + 1 }) throw ArticleMissing()
        if (budget / 4 < MAX_ARTICLE) throw UsenetMemoryLow()
        thread(name = "trvl-nntp-0", isDaemon = true) { work() }
        lock.withLock {
            awaitPart(0) { false }
            for (i in 1 until slots) thread(name = "trvl-nntp-$i", isDaemon = true) { work() }
        }
    }

    private fun allowed(account: UsenetAccount): Int {
        val (cap, until) = refused[account.id] ?: return account.connections
        return if (System.nanoTime() - until < 0) minOf(cap, account.connections) else account.connections
    }

    private fun wanted(index: Int) = index == tail || index in cursor until cursor + window

    // One slot can visit several servers. A low-memory device can still reach every backup.
    private fun next(current: UsenetAccount?): Pair<Int, UsenetAccount>? = lock.withLock {
        var idle = TimeUnit.SECONDS.toNanos(15L + connections.values.sum())
        while (!closed) {
            if (current != null && idle <= 0) return null
            val stop = minOf(file.segments.size, cursor + window)
            for (slot in (if (tail >= 0) cursor - 1 else cursor) until stop) {
                if (busy.size >= target) break
                val i = if (slot < cursor) tail else slot
                if (i in cache || i in busy || i in errors) continue
                val attempted = tried[i].orEmpty()
                val tier = tiers.firstOrNull { servers -> servers.any { it.id !in attempted } } ?: continue
                val account = current?.takeIf { it in tier && it.id !in attempted }
                    ?: tier.filter { it.id !in attempted && connections.getOrDefault(it.id, 0) < allowed(it) }
                        .minByOrNull { connections.getOrDefault(it.id, 0) } ?: continue
                if (current != account) {
                    if (current != null) connections[current.id] = connections.getValue(current.id) - 1
                    connections[account.id] = connections.getOrDefault(account.id, 0) + 1
                }
                busy += i
                return i to account
            }
            if (current == null) changed.await() else idle = changed.awaitNanos(idle)
        }
        null
    }

    private fun work() {
        var current: UsenetAccount? = null
        var client: NntpClient? = null
        fun disconnect() {
            client?.let { c -> lock.withLock { clients.remove(c) }; c.close() }
            client = null
        }
        try {
            while (true) {
                val job = next(current)
                if (job == null) {
                    disconnect()
                    lock.withLock {
                        current?.let { connections[it.id] = connections.getValue(it.id) - 1 }
                        current = null
                        changed.signalAll()
                        if (closed) return
                    }
                    continue
                }
                val (index, account) = job
                var connected = client != null && account == current
                if (account != current) {
                    disconnect()
                    current = account
                }
                try {
                    val connection = client ?: newClient(account).also { c ->
                        client = c
                        lock.withLock { if (closed) return; clients += c }
                        c.connect()
                        connected = true
                    }
                    val bytes = lock.withLock {
                        if (closed || !wanted(index)) null
                        else recycled.removeLastOrNull() ?: ByteArray(if (partSize == 0) MAX_ARTICLE else partSize)
                    } ?: continue
                    val (total, begin, size) = connection.fetch(file.segments[index], bytes)
                    received.addAndGet(size.toLong())
                    lock.withLock {
                        val stride = if (partSize == 0) size else partSize
                        val start = index.toLong() * stride
                        if (size !in 1..bytes.size || total <= 0 || (total - 1) / stride != file.segments.lastIndex.toLong() ||
                            begin != start || size.toLong() != minOf(stride.toLong(), total - start) ||
                            (totalSize != 0L && totalSize != total)) throw NntpException("Invalid yEnc range")
                        if (partSize == 0) {
                            totalSize = total
                            partSize = size
                            slots = workerCount(budget, size, ceiling)
                            // Reserve a stale article per in-flight worker after a seek.
                            val cacheBytes = budget - playerBytes - slots * size
                            val maxWindow = (cacheBytes / 4096).coerceAtLeast(1)
                            window = (cacheBytes / size).coerceIn(1, minOf(maxWindow, file.segments.size))
                            if (window >= 3 && window < file.segments.size) {
                                tail = file.segments.lastIndex
                                window--
                            }
                        }
                        if (!closed && wanted(index)) {
                            cache[index] = if (size == bytes.size) bytes else bytes.copyOf(size)
                        }
                        forget { it == index }
                        if (wanted(index)) target = demand(target, cache.size, window, slots)
                    }
                } catch (e: Exception) {
                    if (e !is ArticleMissing) disconnect()
                    lock.withLock {
                        val others = connections.getValue(account.id) - 1
                        if (!connected && others > 0) {
                            // Over the server's own limit, or a passing fault: the article is not to blame.
                            refused[account.id] = others to System.nanoTime() + REFUSED_NANOS
                            connections[account.id] = others
                            current = null
                        } else if (wanted(index)) {
                            failed(index, account, e)
                        }
                    }
                } finally {
                    lock.withLock { busy -= index; changed.signalAll() }
                }
            }
        } finally {
            disconnect()
        }
    }

    /** Every account gets its turn; those that only lost the connection get a few more. Called with the lock held. */
    private fun failed(index: Int, account: UsenetAccount, e: Exception) {
        val attempted = tried.getOrPut(index) { HashSet() }
        attempted += account.id
        if (e is IOException && e !is ArticleMissing) broken.getOrPut(index) { HashSet() } += account.id
        if (tiers.any { tier -> tier.any { it.id !in attempted } }) return
        val again = broken.remove(index)
        val round = rounds.getOrDefault(index, 0)
        if (again == null || round == RETRY_MS.size) {
            errors[index] = if (e is ArticleMissing) e else NntpException("Usenet download failed")
            return
        }
        rounds[index] = round + 1
        // The article stays busy meanwhile, so no other worker picks it up early.
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RETRY_MS[round])
        while (!closed) {
            val left = until - System.nanoTime()
            if (left <= 0) break
            changed.awaitNanos(left)
        }
        attempted -= again
    }

    private fun forget(which: (Int) -> Boolean) {
        for (keys in listOf(errors.keys, tried.keys, broken.keys, rounds.keys)) keys.removeAll(which)
    }

    private fun awaitPart(index: Int, cancelled: () -> Boolean): ByteArray {
        var left = TimeUnit.MINUTES.toNanos(2)
        while (!closed && !cancelled()) {
            cache[index]?.let { return it }
            errors[index]?.let { failure = it; throw it }
            if (left <= 0) throw NntpException("Usenet read timed out").also { failure = it }
            try {
                left = changed.awaitNanos(left)
            } catch (_: InterruptedException) {
                throw InterruptedIOException()
            }
        }
        throw InterruptedIOException()
    }

    fun read(position: Long, dst: ByteArray, offset: Int, length: Int, cancelled: () -> Boolean): Int = lock.withLock {
        if (position >= totalSize) return -1
        val index = (position / partSize).toInt()
        if (index != cursor) {
            if (index !in cache) target = slots
            cursor = index
            val entries = cache.entries.iterator()
            while (entries.hasNext()) {
                val entry = entries.next()
                if (!wanted(entry.key)) {
                    if (entry.value.size == partSize) recycled.addLast(entry.value)
                    entries.remove()
                }
            }
            target = demand(target, cache.size, window, slots)
            forget { !wanted(it) }
            changed.signalAll()
        }
        val bytes = cache[index] ?: awaitPart(index, cancelled)
        val within = (position % partSize).toInt()
        val n = minOf(length, bytes.size - within)
        bytes.copyInto(dst, offset, within, within + n)
        n
    }

    fun wakeReaders() = lock.withLock { changed.signalAll() }

    override fun close() {
        val active = lock.withLock {
            closed = true
            cache.clear()
            recycled.clear()
            changed.signalAll()
            clients.toList().also { clients.clear() }
        }
        active.forEach { it.close() }
    }

    private companion object {
        /** Waits before trying a broken connection again. */
        val RETRY_MS = longArrayOf(250, 1_000, 3_000)
        val REFUSED_NANOS = TimeUnit.SECONDS.toNanos(30)
    }
}

internal fun demand(current: Int, buffered: Int, window: Int, slots: Int): Int = when {
    buffered * 4 <= window -> minOf(slots, current + 1)
    buffered * 4 >= window * 3 -> maxOf(1, current - 1)
    else -> current
}

internal fun workerCount(budget: Int, stride: Int, ceiling: Int): Int {
    require(stride in 1..MAX_ARTICLE && budget / 4 >= stride && ceiling > 0)
    return minOf(ceiling, budget / 4 / stride)
}
