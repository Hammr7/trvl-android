package com.trvl.app.catalog

/** One choice above a title's files. Choices in the same [group] exclude each other; the rest add up. */
enum class SourceFilter(val group: Int, val matches: (Source) -> Boolean) {
    UHD(0, { it.quality == Quality.UHD }),
    FHD(0, { it.quality == Quality.FHD }),
    HD(0, { it.quality == Quality.HD }),
    HDR(1, { it.hdr }),
    TRUEHD(6, { it.hasAudio("TrueHD") }),
    DTS(6, { s -> s.audioCodecs.any { it.startsWith("DTS") } }),
    DDP(6, { it.hasAudio("DD+") }),
    DD(6, { it.hasAudio("DD") }),
    ATMOS(2, { it.atmos }),
    REMUX(3, { it.remux }),
    SPANISH(4, { "es" in it.languages || SourceInfo.LATIN_AMERICAN in it.languages }),
    ENGLISH(5, { "en" in it.languages }),
    ;

    companion object {
        /** Only the filters that would leave out some of [sources] but not all: the others change nothing. */
        fun useful(sources: List<Source>): List<SourceFilter> = entries.filter { f -> sources.count(f.matches) in 1 until sources.size }

        fun toggle(chosen: Set<SourceFilter>, f: SourceFilter): Set<SourceFilter> =
            if (f in chosen) chosen - f else chosen.filterTo(mutableSetOf(f)) { it.group != f.group }
    }
}

/** The codec alone: a file that was read also says the channels ("DD 5.1"). */
private fun Source.hasAudio(codec: String) = audioCodecs.any { it.substringBefore(' ') == codec }

fun List<Source>.filteredBy(chosen: Set<SourceFilter>): List<Source> = filter { s -> chosen.all { it.matches(s) } }
