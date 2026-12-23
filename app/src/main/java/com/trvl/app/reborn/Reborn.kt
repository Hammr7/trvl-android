package com.trvl.app.reborn

import com.trvl.app.catalog.*
import com.trvl.app.net.httpGet
import com.trvl.app.net.httpRequest
import com.trvl.app.usenet.*
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import org.json.JSONObject
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

private val identifier = Regex("[A-Za-z0-9_-]{1,128}")
internal fun validBase(value: String) = runCatching {
    val u = URI(value)
    u.scheme == "https" && !u.host.isNullOrEmpty() && u.rawUserInfo == null &&
        u.rawQuery == null && u.rawFragment == null && u.port in -1..65535 && u.port != 0 &&
        u.path.split('/').none { it == ".." || it == "." } && u.normalize() == u && value.length <= 2048
}.getOrDefault(false)

internal class Reborn(val base: String, key: String) {
    init { require(validBase(base) && key.length in 1..512 && key.all { it in '!'..'~' }) }
    private val headers = mapOf("X-Api-Key" to key)
    /** The HTTP status of the smallest request that needs the key: 401 or 403 when it is refused. */
    fun status(): Int = httpGet("$base/api/v1/public/catalog/popular?type=movie&limit=1&offset=0", 4L shl 20, headers, followRedirects = false).status

    private fun get(path: String): ByteArray {
        val response = httpGet(base + path, 4L shl 20, headers, followRedirects = false)
        if (response.status != 200) throw IOException("Catalog request failed")
        return response.body
    }

    fun page(list: String, type: MediaType, offset: Int, limit: Int): List<JSONObject> {
        val data = get("/api/v1/public/catalog/$list?type=${type.db}&limit=$limit&offset=$offset")
        val items = JSONObject(data.decodeToString()).getJSONArray("items")
        return (0 until minOf(limit, items.length())).mapNotNull { i ->
            val t = items.getJSONObject(i)
            t.takeIf { it.optString("meta_source") == "tmdb" && it.optString("type") == type.db && it.optLong("tmdbid") in 1..Int.MAX_VALUE.toLong() }
        }
    }

    fun search(query: String) = releases(get("/api?t=search&q=" + URLEncoder.encode(query, "UTF-8") + "&limit=100"))

    fun files(type: MediaType, id: Long): List<Release> {
        val mode = if (type == MediaType.MOVIE) "movie" else "tvsearch"
        val result = mutableListOf<Release>()
        var offset = 0
        while (offset < 5000) {
            val page = releases(get("/api?t=$mode&tmdbid=$id&limit=100&offset=$offset"))
            if (page.isEmpty() || result.lastOrNull()?.id == page.last().id) break
            result += page
            if (page.size < 100) break
            offset += page.size
        }
        return result.filter { it.type == type && it.tmdb == id }.distinctBy { it.id }
    }

    fun videos(root: File, id: String): List<NzbFile> {
        require(identifier.matches(id))
        val dir = File(root, "nzb").apply { mkdirs() }
        val cache = File(dir, java.util.UUID.nameUUIDFromBytes("$base/$id".toByteArray()).toString())
        if (cache.isFile) {
            cache.setLastModified(System.currentTimeMillis())
            return cache.inputStream().buffered().use(::parseNzb)
        }
        val tmp = File.createTempFile("download", ".part", dir)
        try {
            val status = tmp.outputStream().buffered().use {
                httpRequest("$base/api?t=get&id=$id", it, MAX_NZB_BYTES.toLong(), headers, followRedirects = false)
            }
            if (status != 200) throw IOException("NZB unavailable")
            val videos = tmp.inputStream().buffered().use(::parseNzb)
            val cap = minOf(256L shl 20, dir.usableSpace / 20)
            var remaining = cap - tmp.length()
            dir.listFiles()?.filter { !it.name.endsWith(".part") }?.sortedByDescending { it.lastModified() }?.forEach {
                remaining -= it.length()
                if (remaining < 0) it.delete()
            }
            if (tmp.length() <= cap) tmp.renameTo(cache)
            return videos
        } finally { tmp.delete() }
    }
}

internal data class Release(val id: String, val name: String, val type: MediaType?, val tmdb: Long?, val attrs: Map<String, String>) {
    fun source(index: Int): Source {
        fun number(key: String) = attrs[key]?.trimStart('S','E')?.toIntOrNull()
        val audio = attrs["audio"].orEmpty()
        return Source(-1L - index, "reborn:$id", Quality.of(attrs["resolution"] ?: name),
            name.contains("HDR", true), name.contains("remux", true),
            attrs["language"].orEmpty().split(',').mapNotNull {
                when (it.trim().lowercase()) { "spa" -> "es"; "eng" -> "en"; "fra", "fre" -> "fr"; "ita" -> "it"; "deu", "ger" -> "de"; else -> it.takeIf { code -> code.length == 2 } }
            }, SourceInfo.audioCodecs(audio), name.contains("atmos", true),
            attrs["size"]?.toLongOrNull() ?: 0, videoCodec = attrs["video"],
            season = number("season"), episode = number("episode"))
    }
}

internal fun releases(bytes: ByteArray): List<Release> {
    val xml = bytes.decodeToString(throwOnInvalidSequence = true)
    require("<!DOCTYPE" !in xml && "<!ENTITY" !in xml && '\u0000' !in xml)
    val builder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> throw IOException("External entity") }
    val doc = builder.parse(org.xml.sax.InputSource(xml.reader()))
    val items = doc.getElementsByTagName("item")
    return (0 until minOf(100, items.length)).mapNotNull { i ->
        val item = items.item(i) as Element
        fun text(key: String) = item.getElementsByTagName(key).item(0)?.textContent.orEmpty().trim()
        val id = text("guid")
        if (!identifier.matches(id)) return@mapNotNull null
        val nodes = item.getElementsByTagNameNS("*", "attr")
        val attrs = mutableMapOf<String, String>()
        for (j in 0 until nodes.length) {
            val a = nodes.item(j) as Element
            attrs[a.getAttribute("name")] = a.getAttribute("value").take(512)
        }
        val type = when (attrs["category"]?.firstOrNull()) { '2' -> MediaType.MOVIE; '5' -> MediaType.SERIES; else -> null }
        val tmdb = attrs["tmdbid"]?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() && attrs["metasource"] == "tmdb" }
        Release(id, text("title").take(512), type, tmdb, attrs)
    }
}

internal fun matchingVideos(files: List<NzbFile>, season: Int?, episode: Int?): List<NzbFile> {
    if (season == null || episode == null) return files
    val token = Regex("""(?i)(?:^|[^a-z0-9])(?:s(\d{1,3})[ ._-]*e|(\d{1,3})x)(\d{1,4})(?!\d)""")
    val matches = files.groupBy { f ->
        val hit = token.find(f.filename)?.groupValues ?: return@groupBy null
        hit[1].ifEmpty { hit[2] }.toInt() == season && hit[3].toInt() == episode
    }
    return matches[true] ?: matches[null].orEmpty()
}
