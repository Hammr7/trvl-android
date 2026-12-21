package com.trvl.app.data

import android.hardware.display.DisplayManager
import android.view.Display
import com.trvl.app.catalog.DeviceCaps
import com.trvl.app.BuildConfig
import com.trvl.app.debrid.Debrid
import com.trvl.app.debrid.DebridException
import com.trvl.app.nebula.NebulaResolver
import com.trvl.app.nebula.ResolvedLink
import com.trvl.app.nebula.ResolverConfig
import java.net.URI

/** Turning a catalog file (`nebula://…`) or a loose hoster link into something to play: resolver → debrid → URL. */
object Playback {
    private val userAgent = "trvl-android/${BuildConfig.VERSION_NAME}"

    /**
     * The address and secret the Nebula provider brought, over the build's (local.properties in debug builds). The
     * identity is trvl's own at its running version, never stored, so it can't go stale after an app update.
     */
    fun resolverConfig(): ResolverConfig {
        fun pick(f: ProviderField, default: String) = secrets.provider(f) ?: default
        return ResolverConfig(
            baseUrl = pick(ProviderField.URL, BuildConfig.RESOLVER_URL),
            userAgent = userAgent,
            client = "trvl",
            version = BuildConfig.VERSION_NAME,
            secret = pick(ProviderField.SECRET, BuildConfig.RESOLVER_SECRET),
        )
    }

    private var resolverFor: Pair<ResolverConfig, NebulaResolver>? = null

    @Synchronized private fun resolver(): NebulaResolver {
        val config = resolverConfig()
        resolverFor?.takeIf { it.first == config }?.let { return it.second }
        return NebulaResolver(config, userAgent).also { resolverFor = config to it }
    }

    /** Set by [com.trvl.app.TrvlApp] at start. */
    lateinit var secrets: Secrets
    lateinit var displays: DisplayManager

    /** What the screen shows now, asked each time: a TV box can move to another screen. For [com.trvl.app.catalog.SourcePicker]. */
    fun deviceCaps(): DeviceCaps {
        @Suppress("DEPRECATION")
        val hdr = displays.getDisplay(Display.DEFAULT_DISPLAY)?.hdrCapabilities?.supportedHdrTypes
        return DeviceCaps(hdr = hdr != null && hdr.isNotEmpty())
    }

    /** Hosters that only stream through a debrid service. */
    private val debridHosts = setOf("1fichier.com")

    /**
     * The playable URL. `nebula://` goes through the resolver; any link then through the configured debrid
     * services in [Debrid] order, moving on when one can't handle it. Blocking: call off the main thread. Throws
     * ResolveException or DebridException (NO_DEBRID when a hoster link needs an account that isn't set).
     */
    fun resolve(uri: String): ResolvedLink {
        val link = if (uri.startsWith("nebula://")) resolver().resolve(uri) else ResolvedLink(uri, null)
        val host = runCatching { URI(link.url).host?.lowercase() }.getOrNull().orEmpty()
        val needsDebrid = debridHosts.any { host == it || host.endsWith(".$it") }
        val services = Debrid.entries.mapNotNull { d -> secrets.key(d)?.let { d to d.client(it, userAgent) } }
        if (services.isEmpty()) {
            if (needsDebrid) throw DebridException(NO_DEBRID, null)
            return link
        }
        var last: DebridException? = null
        for ((d, service) in services) {
            try {
                return link.copy(url = service.unlock(link.url), via = d.label)
            } catch (e: DebridException) {
                if (!e.unsupported) throw e
                last = e
            }
        }
        // No service takes it: direct links (not a hoster) play as they are.
        if (needsDebrid) throw last!!
        return link
    }

    const val NO_DEBRID = "NO_DEBRID"

    private class Cached(val link: ResolvedLink, val at: Long)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Cached>()

    /** [resolve], reusing a link resolved in the last [LINK_TTL_MS] (by [LinkPrefetch] or an earlier play). */
    fun resolveCached(uri: String): ResolvedLink {
        val now = System.currentTimeMillis()
        cache[uri]?.takeIf { now - it.at < LINK_TTL_MS }?.let { return it.link }
        val link = resolve(uri)
        if (cache.size >= CACHE_MAX) cache.entries.removeIf { now - it.value.at >= LINK_TTL_MS }.also { if (cache.size >= CACHE_MAX) cache.clear() }
        cache[uri] = Cached(link, now)
        return link
    }

    fun isCached(uri: String) = cache[uri]?.let { System.currentTimeMillis() - it.at < LINK_TTL_MS } == true

    /** An expired or refused link: the next [resolveCached] asks again. */
    fun forget(uri: String) { cache.remove(uri) }

    private const val LINK_TTL_MS = 10 * 60_000L
    private const val CACHE_MAX = 16
}
