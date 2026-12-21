package com.trvl.app.usenet

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

internal const val MAX_ARTICLE = 2 * 1024 * 1024
const val MAX_NZB_BYTES = 32 * 1024 * 1024
class PackedRelease : IOException("Choose a plain video instead of an archive")

internal fun validArticleId(id: String): Boolean {
    if (id.length !in 3..500 || id.first() != '<' || id.last() != '>') return false
    for (i in 1 until id.lastIndex) {
        if (id[i] !in '!'..'~' || id[i] == '<' || id[i] == '>') return false
    }
    return true
}

class NzbSegment(val number: Int, val messageId: String)

/** No raw XML or group lists are retained. The server is queried by article ID. */
class NzbFile internal constructor(val filename: String, val segments: List<NzbSegment>, val approxBytes: Long)

private val mediaName = Regex("""(?:^|["\s])([^"]+?\.(?:mkv|mp4|m4v|mov|avi|ts|m2ts|webm))(?=["\s]|$)""", RegexOption.IGNORE_CASE)
private val packed = Regex("""\.(?:rar|r\d\d|7z|zip|\d{3})(?=["\s.]|$)""", RegexOption.IGNORE_CASE)
private val extra = Regex("""\.(?:par2|nfo|sfv|nzb|srr|srs|txt|url|exe|jpe?g|png|srt|ass|sub|idx)\s*$""", RegexOption.IGNORE_CASE)
private val sample = Regex("""\bsample\b""", RegexOption.IGNORE_CASE)

internal enum class NzbName { VIDEO, UNNAMED, OTHER }

/** UNNAMED: an obfuscated release may hide the video behind a name without an extension; the player looks at the content. */
internal fun nzbName(filename: String): NzbName = when {
    packed.containsMatchIn(filename) || sample.containsMatchIn(filename) -> NzbName.OTHER
    mediaName.containsMatchIn(filename) -> NzbName.VIDEO
    filename.isBlank() || extra.containsMatchIn(filename) -> NzbName.OTHER
    else -> NzbName.UNNAMED
}

private class LimitedNzb(input: InputStream) : FilterInputStream(input) {
    private var remaining = MAX_NZB_BYTES

    override fun read(): Int {
        val value = super.read()
        if (value >= 0 && --remaining < 0) throw IOException("NZB too large")
        return value
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, minOf(len, remaining + 1))
        if (n > 0) remaining -= n
        if (remaining < 0) throw IOException("NZB too large")
        return n
    }
}

/** Read the NZB off the UI thread. The caller owns [input] and chooses among videos, largest first. */
fun parseNzb(input: InputStream): List<NzbFile> {
    val xml = XmlPullParserFactory.newInstance().newPullParser()
    xml.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    xml.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    xml.setInput(LimitedNzb(input), null)
    // Leave room for the rest of the app when a small XML document expands into many Java objects.
    val runtime = Runtime.getRuntime()
    val headroom = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
    val indexBudget = minOf(runtime.maxMemory() / 3, headroom / 2)
    var indexBytes = 0L
    val videos = ArrayList<NzbFile>()
    val unnamed = ArrayList<NzbFile>()
    var kind = NzbName.OTHER
    var archiveSeen = false
    var fileCount = 0
    var name: String? = null
    var parts = ArrayList<NzbSegment>()
    var size = 0L
    var inSegments = false
    while (true) {
        val event = xml.nextToken()
        require(xml.depth <= 16)
        when (event) {
            XmlPullParser.DOCDECL -> require('[' !in xml.text.orEmpty())
            XmlPullParser.START_TAG -> when {
                xml.depth == 1 -> require(xml.name == "nzb")
                xml.depth == 2 && xml.name == "file" -> {
                    require(++fileCount <= 4096)
                    val subject = xml.getAttributeValue(null, "subject").orEmpty()
                    require(subject.length <= 2048 && subject.none { it.isISOControl() })
                    val filename = subject.substringAfter('"', subject).substringBefore('"')
                    archiveSeen = archiveSeen || packed.containsMatchIn(filename)
                    kind = nzbName(filename)
                    name = when (kind) {
                        NzbName.VIDEO -> mediaName.find(filename)?.groupValues?.get(1)
                        NzbName.UNNAMED -> filename.takeIf { videos.isEmpty() }
                        NzbName.OTHER -> null
                    }
                    size = 0
                    parts = ArrayList()
                }
                xml.depth == 3 && xml.name == "segments" -> inSegments = true
                xml.name == "segment" && name != null -> {
                    require(xml.depth == 4 && inSegments)
                    val index = requireNotNull(xml.getAttributeValue(null, "number")?.toIntOrNull())
                    val bytes = requireNotNull(xml.getAttributeValue(null, "bytes")?.toIntOrNull())
                    require(index > 0 && bytes in 1..MAX_ARTICLE)
                    val raw = xml.nextText().trim()
                    val id = if (raw.startsWith('<')) raw else "<$raw>"
                    require(validArticleId(id))
                    // Allow for the segment, list slot, string and backing storage, including UTF-16 on old ART.
                    indexBytes += 96L + id.length * 2
                    if (indexBytes > indexBudget) throw UsenetMemoryLow()
                    parts.add(NzbSegment(index, id))
                    size += bytes
                }
            }
            XmlPullParser.END_TAG -> when {
                xml.depth == 3 && xml.name == "segments" -> inSegments = false
                xml.depth == 2 && xml.name == "file" -> {
                    val video = name
                    if (video != null && parts.isNotEmpty()) {
                        parts.sortBy { it.number }
                        (if (kind == NzbName.VIDEO) videos else unnamed).add(NzbFile(video, parts, size))
                    }
                    name = null
                }
            }
            XmlPullParser.END_DOCUMENT -> break
        }
    }
    if (videos.isEmpty()) {
        if (archiveSeen) throw PackedRelease()
        // One file that outweighs the rest together is the video; many alike are the volumes of an archive.
        val main = unnamed.maxByOrNull { it.approxBytes }
        if (main != null && main.approxBytes > unnamed.sumOf { it.approxBytes } / 2) return listOf(main)
        throw IOException("No playable file in NZB")
    }
    return videos.sortedByDescending { it.approxBytes }
}
